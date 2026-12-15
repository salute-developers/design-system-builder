package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import java.security.MessageDigest

/** Полностью импортирует проверенный ZIP в одной транзакции, без клиентской компенсации. */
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

    /** Чтение файла не удерживает транзакцию базы данных. */
    suspend fun execute(
        context: DsRequestContext,
        bytes: ByteArray,
        name: String?,
        projectName: String?,
        key: String?,
    ): DsResult<ImportedDesignSystem> {
        val allowed = authorize(context)
        if (allowed is DsResult.Failure) return allowed
        val parsed = archives.read(bytes)
        if (parsed is DsResult.Failure) return parsed
        val archive = (parsed as DsResult.Success).value
        val selectedName = name?.trim()?.takeIf(String::isNotEmpty) ?: archive.name
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        return if (selectedName.length > 255) {
            DsResult.Failure(DsFailure.InvalidRequest("invalid_name"))
        } else {
            createSystem.withCompatibleCore(context) { compose, web ->
                var failure: DsFailure? = null
                val result = repeats.execute(
                    context,
                    key,
                    "import-design-system",
                    mapOf("archive" to hash, "name" to name, "projectName" to projectName),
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
    }

    private suspend fun create(
        context: DsRequestContext,
        archive: ParsedThemeArchive,
        name: String,
        projectName: String?,
        compose: java.util.UUID?,
        web: java.util.UUID?,
    ): DsResult<ImportedDesignSystem> {
        val created = createSystem.createInTransaction(
            context,
            CreateDesignSystem(name, projectName?.takeIf(String::isNotBlank) ?: name, null),
            definitions = archive.definitions,
            composeReleaseId = compose,
            webSelection = WebSeedSelection(web, null),
        )
        if (created is DsResult.Failure) return created
        val system = (created as DsResult.Success).value
        val tokens = aggregate.listTokens(context.projectId, DesignSystemId(system.id.value), null, null)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val ids = tokens.associate { it.name to it.id }
        return when (val theme = createTheme.create(context, system.id.value, "${name}_default", archive.values, ids)) {
            is DsResult.Failure -> theme
            is DsResult.Success -> DsResult.Success(ImportedDesignSystem(system.id.value, theme.value, name))
        }
    }
}
