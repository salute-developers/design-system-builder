package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import java.security.MessageDigest
import java.util.UUID

/** Полностью импортирует проверенный ZIP со всеми темами в одной транзакции, без клиентской компенсации. */
class ImportDesignSystemUseCase(
    private val policy: DsAccessPolicy,
    private val archives: ThemeArchiveReader,
    private val createSystem: CreateDesignSystemUseCase,
    private val aggregate: DesignSystemAggregateRepository,
    private val createTheme: ImportedThemeCreator,
    private val repeats: IdempotentCreateExecutor,
) {
    /** Проверяет доступ до чтения архива. */
    fun authorize(context: DsRequestContext): DsResult<Unit> {
        val system = policy.require(context, "design-systems:write")
        return if (system is DsResult.Failure) system else policy.require(context, "tenants:write")
    }

    /**
     * Чтение файла не удерживает транзакцию базы данных. Имя системы — [name], а без него — имя файла
     * [fileName] архива; оно входит в хеш повтора, только когда [name] не передано.
     */
    @Suppress("LongParameterList", "ReturnCount")
    suspend fun execute(
        context: DsRequestContext,
        bytes: ByteArray,
        name: String?,
        projectName: String?,
        key: String?,
        fileName: String? = null,
    ): DsResult<ImportedDesignSystem> {
        val allowed = authorize(context)
        if (allowed is DsResult.Failure) return allowed
        val explicitName = name?.trim()?.takeIf(String::isNotEmpty)
        val selectedName = explicitName ?: ArchiveFileName.designSystemName(fileName)
        if (selectedName == null || selectedName.length > MAX_NAME) {
            return DsResult.Failure(
                DsFailure.InvalidRequest("invalid_name", message = "Укажите имя дизайн-системы до 255 символов"),
            )
        }
        val parsed = archives.read(bytes)
        if (parsed is DsResult.Failure) return parsed
        val archive = (parsed as DsResult.Success).value
        archive.tenants.map(
            createTheme::validate,
        ).firstOrNull { it is DsResult.Failure }?.let { return it as DsResult.Failure }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val request = buildMap {
            put("archive", hash)
            put("name", name)
            put("projectName", projectName)
            if (explicitName == null) put("fileName", fileName)
        }
        return createSystem.withCompatibleCore(context) { compose, web ->
            var failure: DsFailure? = null
            val result = repeats.execute(
                context,
                key,
                "import-design-system",
                request,
                { null },
                {
                    when (val created = create(context, archive, selectedName, projectName, compose, web)) {
                        is DsResult.Success -> created.value
                        is DsResult.Failure -> {
                            failure = created.error
                            null
                        }
                    }
                },
                ImportedDesignSystem::designSystemId,
            )
            failure?.let { DsResult.Failure(it) } ?: result
        }
    }

    @Suppress("LongParameterList", "ReturnCount")
    private suspend fun create(
        context: DsRequestContext,
        archive: ParsedDesignSystemArchive,
        name: String,
        projectName: String?,
        compose: UUID?,
        web: UUID?,
    ): DsResult<ImportedDesignSystem> {
        val created = createSystem.createInTransaction(
            context,
            CreateDesignSystem(name, projectName?.takeIf(String::isNotBlank) ?: name, null),
            definitions = archive.definitions(),
            composeReleaseId = compose,
            webSelection = WebSeedSelection(web, null),
        )
        if (created is DsResult.Failure) return created
        val system = (created as DsResult.Success).value
        val tokens = aggregate.listTokens(context.projectId, DesignSystemId(system.id.value), null, null)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val ids = tokens.associate { it.name.lowercase() to it.id }
        val tenants = archive.tenants.map { tenant ->
            when (val theme = createTheme.create(context, system.id.value, tenant, ids)) {
                is DsResult.Failure -> return theme
                is DsResult.Success -> ImportedTenant(theme.value, tenant.name)
            }
        }
        return DsResult.Success(ImportedDesignSystem(system.id.value, tenants.first().id, name, tenants))
    }

    private companion object {
        const val MAX_NAME = 255
    }
}
