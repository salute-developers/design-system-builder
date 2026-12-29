package com.dsbuilder.ds.themes.application

import com.dsbuilder.authorization.ProjectScope
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.UniqueKeyLockRepository
import com.dsbuilder.ds.themes.application.colortokens.ColorTokenRepository
import com.dsbuilder.ds.themes.application.palette.TenantPaletteRepository
import com.dsbuilder.ds.themes.application.tokengroups.TokenGroupRepository
import com.dsbuilder.ds.themes.domain.Tenant
import com.dsbuilder.ds.themes.domain.TenantTokenValue
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import kotlinx.serialization.json.JsonElement

/** Creates a theme only below an accessible design system, with token values and its own palette copy. */
class CreateTenantUseCase(
    private val policy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val repository: TenantRepository,
    private val tokenValueInitializer: TenantTokenValueInitializer,
    private val paletteRepository: TenantPaletteRepository,
    private val repeatedCreates: IdempotentCreateExecutor,
    private val uniqueKeys: UniqueKeyLockRepository,
    private val tokenGroups: TokenGroupRepository,
    private val tokens: ColorTokenRepository,
) {
    private val checks = TenantTokenValueChecks(tokens, paletteRepository)

    /** Performs the execute operation. */
    suspend fun execute(
        context: DsRequestContext,
        command: CreateTenant,
        idempotencyKey: String? = null,
    ): DsResult<Tenant> = when (
        val allowed = policy.require(context, ProjectScope.TENANTS_WRITE)
    ) {
        is DsResult.Failure -> allowed
        is DsResult.Success -> if (command.initialValues.hasDuplicateKey()) {
            DsResult.Failure(DsFailure.InvalidRequest("invalid_body"))
        } else {
            create(context, command, idempotencyKey)
        }
    }

    private suspend fun create(
        context: DsRequestContext,
        command: CreateTenant,
        idempotencyKey: String?,
    ): DsResult<Tenant> = transactions.required(context.copy(journalBatch = true)) {
        createInTransaction(context, command, idempotencyKey)
    }

    /** Создаёт тему в общей транзакции серверного импорта; права проверяет вызывающий сценарий. */
    suspend fun createInTransaction(
        context: DsRequestContext,
        command: CreateTenant,
        idempotencyKey: String? = null,
    ): DsResult<Tenant> {
        // Отказ проверки переданных значений возвращается из транзакции и откатывает созданную тему.
        var rejected: DsFailure? = null
        val created = repeatedCreates.execute(
            context,
            idempotencyKey,
            "create-tenant",
            command,
            { id -> repository.findAccessible(context.projectId, id) },
            {
                repository.createOwned(context.projectId, command)?.let { tenant ->
                    val archive = command.archive
                    rejected = if (archive == null) {
                        initialize(tenant, command.initialValues)
                    } else {
                        initializeArchived(context, tenant, command.initialValues, archive)
                    }
                    tenant.takeIf { rejected == null }
                }
            },
            Tenant::id,
            validateCreate = {
                command.name?.let { name ->
                    val normalizedName = name.trim().lowercase()
                    uniqueKeys.lock(command.designSystemId, "tenant", normalizedName)
                    if (repository.nameExists(
                            context.projectId,
                            command.designSystemId,
                            normalizedName,
                        )
                    ) {
                        DsFailure.Conflict("TENANT_NAME_CONFLICT")
                    } else {
                        null
                    }
                }
            },
        )
        return rejected?.let { DsResult.Failure(it) } ?: created
    }

    /**
     * Записывает начальные значения, палитру и цветовые группы новой темы. Возвращает отказ, если переданные значения
     * ссылаются на чужой токен или недопустимы для палитры темы.
     */
    private suspend fun initialize(tenant: Tenant, values: List<TenantTokenValueInput>): DsFailure? {
        val stored = checks.storedForm(values)
        if (!tokenValueInitializer.initialize(tenant, stored)) {
            return DsFailure.InvalidRequest("invalid_tenant_token")
        }
        paletteRepository.initialize(tenant.id)
        tokenGroups.initializeColor(tenant.designSystemId)
        // Правило цветовых значений зависит от палитры темы, поэтому проверка идёт после её инициализации.
        return checks.colorViolation(tenant.id, stored)
    }

    /**
     * Тема из архива: палитра из архива пишется до значений, чтобы хранимая форма значений раскрывалась и проверялась
     * по ней. Значение из `stored` берётся, если раскрывается в значение файла; иначе файл правили после экспорта, и
     * берётся значение файла.
     */
    private suspend fun initializeArchived(
        context: DsRequestContext,
        tenant: Tenant,
        values: List<TenantTokenValueInput>,
        archive: ArchivedTenantInput,
    ): DsFailure? {
        val palette = archive.palette
        // Значения из `stored` проверяются по шаблону до записи значений: строки общей палитры нужны уже здесь.
        tokenValueInitializer.preparePalette()
        if (palette == null) {
            paletteRepository.initialize(tenant.id)
        } else {
            paletteRepository.initializeFrom(tenant.id, palette, archive.tokenIds)
        }
        val chosen = when (val result = chooseStored(context, tenant, values, archive.stored)) {
            is DsResult.Failure -> return result.error
            is DsResult.Success -> result.value
        }
        val stored = checks.storedForm(chosen)
        if (!tokenValueInitializer.initialize(tenant, stored, archive.flags)) {
            return DsFailure.InvalidRequest("invalid_tenant_token")
        }
        tokenGroups.initializeColor(tenant.designSystemId)
        return checks.archiveViolation(tenant.id, stored)
    }

    @Suppress("ReturnCount")
    private suspend fun chooseStored(
        context: DsRequestContext,
        tenant: Tenant,
        values: List<TenantTokenValueInput>,
        stored: Map<TenantValueKey, JsonElement>,
    ): DsResult<List<TenantTokenValueInput>> {
        if (stored.isEmpty()) return DsResult.Success(values)
        val candidates = values.mapNotNull { value ->
            stored[TenantValueKey(value.tokenId, value.platform, value.mode)]?.let { value to value.copy(value = it) }
        }
        val files = checks.storedForm(candidates.map { it.first })
        val archived = checks.storedForm(candidates.map { it.second })
        // Ссылка из `stored`, которую палитра темы не раскрывает, — ошибка архива, а не повод молча взять файл.
        checks.archiveViolation(tenant.id, archived)?.let { failure ->
            val invalid = failure as? DsFailure.InvalidRequest ?: return DsResult.Failure(failure)
            return DsResult.Failure(invalid.copy(details = invalid.details + ("source" to "stored")))
        }
        val types = tokens.tokenTypes(candidates.map { it.first.tokenId }.distinct())
        val publisher = TokenValuePublisher(
            paletteRepository.snapshot(context.projectId, tenant.id)?.forValueResolution(),
        )
        val published = { value: TenantTokenValueInput ->
            publisher.publish(listOf(value.preview(tenant.id, types[value.tokenId]))).single().value
        }
        val accepted = candidates.indices.filter { published(files[it]) == published(archived[it]) }
            .associate { candidates[it].first to candidates[it].second }
        return DsResult.Success(values.map { accepted[it] ?: it })
    }
}

/** Значение в форме чтения для сравнения опубликованных форм до записи. */
private fun TenantTokenValueInput.preview(tenantId: java.util.UUID, type: ThemeTokenType?) = TenantTokenValue(
    id = java.util.UUID.randomUUID(),
    tokenId = tokenId,
    tenantId = tenantId,
    paletteId = paletteId,
    platform = platform.wireValue,
    mode = mode?.wireValue,
    value = value,
    editRevision = 0,
    createdAt = java.time.Instant.EPOCH,
    updatedAt = java.time.Instant.EPOCH,
    tokenType = type,
)
