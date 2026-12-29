package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.authorization.ProjectScope
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.UniqueKeyLockRepository
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemTokenSummary
import java.security.MessageDigest
import java.util.UUID

/**
 * Импортирует все или выбранные темы архива в существующую дизайн-систему одной транзакцией: недостающие
 * определения создаются, тема с занятым именем даёт `409` без записи.
 */
@Suppress("LongParameterList")
class ImportTenantsUseCase(
    private val policy: DsAccessPolicy,
    private val archives: ThemeArchiveReader,
    private val transactions: TransactionRunner,
    private val systems: DesignSystemRepository,
    private val aggregate: DesignSystemAggregateRepository,
    private val definitions: ImportedDefinitionWriter,
    private val createTheme: ImportedThemeCreator,
    private val uniqueKeys: UniqueKeyLockRepository,
    private val repeats: IdempotentCreateExecutor,
) {
    /** Проверяет права до чтения архива. */
    fun authorize(context: DsRequestContext): DsResult<Unit> {
        val tenants = policy.require(context, ProjectScope.TENANTS_WRITE)
        return if (tenants is DsResult.Failure) tenants else policy.require(context, ProjectScope.TOKENS_WRITE)
    }

    /** Дизайн-система доступна проекту для записи; проверяется до чтения архива. */
    suspend fun writable(context: DsRequestContext, designSystemId: UUID): DsResult<Unit> =
        transactions.readOnly {
            val system = systems.findAccessible(context.projectId, DesignSystemId(designSystemId))
            if (system?.projectId == context.projectId) DsResult.Success(Unit) else DsResult.Failure(DsFailure.NotFound)
        }

    /** Чтение файла не удерживает транзакцию базы данных. [selected] — имена тем архива или `null` для всех. */
    @Suppress("ReturnCount")
    suspend fun execute(
        context: DsRequestContext,
        designSystemId: UUID,
        bytes: ByteArray,
        selected: List<String>?,
        key: String?,
    ): DsResult<ImportedTenants> {
        authorize(context).let { if (it is DsResult.Failure) return it }
        writable(context, designSystemId).let { if (it is DsResult.Failure) return it }
        val parsed = archives.read(bytes)
        if (parsed is DsResult.Failure) return parsed
        val archive = (parsed as DsResult.Success).value
        val tenants = when (val chosen = select(archive, selected)) {
            is DsResult.Failure -> return chosen
            is DsResult.Success -> chosen.value
        }
        tenants.map(createTheme::validate).firstOrNull { it is DsResult.Failure }?.let { return it as DsResult.Failure }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val request = mapOf(
            "archive" to hash,
            "designSystemId" to designSystemId.toString(),
            "tenants" to selected?.map { normalized(it) }?.sorted(),
        )
        return transactions.required(context.copy(journalBatch = true)) {
            var failure: DsFailure? = null
            val result = repeats.execute(
                context,
                key,
                "import-tenants",
                request,
                { null },
                {
                    when (val created = create(context, designSystemId, archive, tenants)) {
                        is DsResult.Success -> created.value
                        is DsResult.Failure -> {
                            failure = created.error
                            null
                        }
                    }
                },
                ImportedTenants::designSystemId,
                validateCreate = { conflict(context, designSystemId, archive, tenants) },
            )
            failure?.let { DsResult.Failure(it) } ?: result
        }
    }

    private fun select(
        archive: ParsedDesignSystemArchive,
        selected: List<String>?,
    ): DsResult<List<ParsedArchiveTenant>> {
        if (selected == null) return DsResult.Success(archive.tenants)
        val names = selected.map(::normalized)
        val known = archive.tenants.associateBy { normalized(it.name) }
        val unknown = names.filter { it !in known }
        return when {
            names.isEmpty() -> invalidSelection("Не выбрано ни одной темы")
            names.toSet().size != names.size -> invalidSelection("Тема выбрана дважды")
            unknown.isNotEmpty() -> invalidSelection("В архиве нет тем: ${unknown.joinToString()}")
            else -> DsResult.Success(archive.tenants.filter { normalized(it.name) in names.toSet() })
        }
    }

    /** Блокирует имена тем и токенов в устойчивом порядке и проверяет занятые имена тем. */
    private suspend fun conflict(
        context: DsRequestContext,
        designSystemId: UUID,
        archive: ParsedDesignSystemArchive,
        tenants: List<ParsedArchiveTenant>,
    ): DsFailure? {
        definitions.lock(designSystemId)
        tenants.map { normalized(it.name) }.sorted().forEach { uniqueKeys.lock(designSystemId, "tenant", it) }
        archive.definitions(tenants).map { it.name.trim().lowercase() }.sorted()
            .forEach { uniqueKeys.lock(designSystemId, "token", it) }
        val existing = aggregate.listTenants(context.projectId, DesignSystemId(designSystemId))
            ?: return DsFailure.NotFound
        val taken = existing.mapNotNull { it.name?.let(::normalized) }.toSet()
        val conflicts = tenants.filter { normalized(it.name) in taken }.map { it.name }
        return conflicts.takeIf { it.isNotEmpty() }?.let { names ->
            DsFailure.Conflict(
                "TENANT_NAME_CONFLICT",
                message = "В дизайн-системе уже есть темы: ${names.joinToString()}",
                textDetails = mapOf("names" to names),
            )
        }
    }

    @Suppress("ReturnCount")
    private suspend fun create(
        context: DsRequestContext,
        designSystemId: UUID,
        archive: ParsedDesignSystemArchive,
        tenants: List<ParsedArchiveTenant>,
    ): DsResult<ImportedTenants> {
        val tokens = aggregate.listTokens(context.projectId, DesignSystemId(designSystemId), null, null)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val existing = tokens.associateBy { it.name.lowercase() }
        val declared = archive.definitions(tenants)
        declared.firstOrNull { incompatible(it, existing[it.name.lowercase()]) }?.let { definition ->
            val current = existing.getValue(definition.name.lowercase())
            return DsResult.Failure(
                DsFailure.InvalidRequest(
                    "THEME_ARCHIVE_INVALID",
                    details = mapOf("token" to definition.name),
                    message = "Токен ${definition.name} уже есть в дизайн-системе с типом ${current.type}, " +
                        "а в архиве объявлен с типом ${definition.type}",
                ),
            )
        }
        val created = definitions.create(
            context,
            designSystemId,
            declared.filter { it.name.lowercase() !in existing },
        )
        val ids = existing.mapValues { it.value.id } + created
        val result = tenants.map { tenant ->
            when (val theme = createTheme.create(context, designSystemId, tenant, ids)) {
                is DsResult.Failure -> return theme
                is DsResult.Success -> ImportedTenant(theme.value, tenant.name)
            }
        }
        val all = aggregate.listTenants(context.projectId, DesignSystemId(designSystemId)).orEmpty().map { it.id }
        definitions.syncFamilies(designSystemId, if (created.isEmpty()) result.map { it.id } else all)
        return DsResult.Success(ImportedTenants(designSystemId, result))
    }

    /** Тип объявления несовместим с существующим определением; пара `color`/`gradient` совместима. */
    private fun incompatible(definition: ImportedTokenDefinition, current: DesignSystemTokenSummary?): Boolean =
        current != null && current.type != definition.type &&
            !(current.type in COLOR_FAMILY && definition.type in COLOR_FAMILY)

    private fun invalidSelection(message: String) =
        DsResult.Failure(DsFailure.InvalidRequest("THEME_ARCHIVE_INVALID", message = message))

    private fun normalized(name: String) = name.trim().replace(Regex("\\s+"), " ").lowercase()

    private companion object {
        val COLOR_FAMILY = setOf("color", "gradient")
    }
}
