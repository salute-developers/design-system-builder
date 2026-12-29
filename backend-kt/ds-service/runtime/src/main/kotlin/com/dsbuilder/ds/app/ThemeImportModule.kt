package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import com.dsbuilder.ds.designsystems.application.ExportDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ExportedThemeReader
import com.dsbuilder.ds.designsystems.application.ImportDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ImportTenantsUseCase
import com.dsbuilder.ds.designsystems.application.ImportedDefinitionWriter
import com.dsbuilder.ds.designsystems.application.ImportedThemeCreator
import com.dsbuilder.ds.designsystems.application.ParsedArchiveTenant
import com.dsbuilder.ds.designsystems.application.ThemeArchiveReader
import com.dsbuilder.ds.designsystems.application.ThemeArchiveWriter
import com.dsbuilder.ds.designsystems.data.imports.ZipThemeArchiveReader
import com.dsbuilder.ds.designsystems.data.imports.ZipThemeArchiveWriter
import com.dsbuilder.ds.themes.application.ArchivedDefinitionWriter
import com.dsbuilder.ds.themes.application.ArchivedTenantInput
import com.dsbuilder.ds.themes.application.ArchivedValueFlags
import com.dsbuilder.ds.themes.application.CreateTenant
import com.dsbuilder.ds.themes.application.CreateTenantUseCase
import com.dsbuilder.ds.themes.application.TenantValueKey
import com.dsbuilder.ds.themes.application.colortokens.ColorTokenFamilyTypeSync
import com.dsbuilder.ds.themes.domain.ColorConfiguration
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import com.dsbuilder.ds.themes.domain.ThemeTokenMode
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.palette.ArchivedPaletteCodec
import com.dsbuilder.ds.themes.domain.palette.ArchivedTenantPalette
import com.dsbuilder.ds.themes.presentation.ColorConfigurationDto
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.koin.dsl.module
import java.util.UUID

/** Связывает модули системы и темы через порты импорта и экспорта без зависимостей между фичами. */
val themeImportModule = module {
    single<ThemeArchiveReader> { ZipThemeArchiveReader() }
    single<ThemeArchiveWriter> { ZipThemeArchiveWriter() }
    factory<ImportedThemeCreator> {
        val create = get<CreateTenantUseCase>()
        val families = ColorTokenFamilyTypeSync(get())
        object : ImportedThemeCreator {
            override fun validate(tenant: ParsedArchiveTenant): DsResult<Unit> =
                when (val details = archivedDetails(tenant)) {
                    is DsResult.Failure -> details
                    is DsResult.Success -> DsResult.Success(Unit)
                }

            override suspend fun create(
                context: DsRequestContext,
                designSystemId: UUID,
                tenant: ParsedArchiveTenant,
                tokenIds: Map<String, UUID>,
            ): DsResult<UUID> {
                val prepared = when (val input = archivedTenant(designSystemId, tenant, tokenIds)) {
                    is DsResult.Failure -> return input
                    is DsResult.Success -> input.value
                }
                return when (val result = create.createInTransaction(context, prepared)) {
                    is DsResult.Failure -> DsResult.Failure(archiveFailure(result.error, tenant, tokenIds))
                    is DsResult.Success -> {
                        families.syncTenantFamilies(designSystemId, result.value.id)
                        DsResult.Success(result.value.id)
                    }
                }
            }
        }
    }
    factory<ImportedDefinitionWriter> {
        val writer = get<ArchivedDefinitionWriter>()
        val families = ColorTokenFamilyTypeSync(get())
        object : ImportedDefinitionWriter {
            override suspend fun lock(designSystemId: UUID) = writer.lock(designSystemId)

            override suspend fun create(
                context: DsRequestContext,
                designSystemId: UUID,
                definitions: List<ImportedTokenDefinition>,
            ): Map<String, UUID> = writer.create(designSystemId, definitions)

            override suspend fun syncFamilies(designSystemId: UUID, tenantIds: Collection<UUID>) {
                tenantIds.sorted().forEach { families.syncTenantFamilies(designSystemId, it) }
            }
        }
    }
    factory<ExportedThemeReader> { RuntimeExportedThemeReader(get(), get(), get(), get(), get()) }
    factory { ImportDesignSystemUseCase(get(), get(), get(), get(), get(), IdempotentCreateExecutor(get())) }
    factory {
        ImportTenantsUseCase(get(), get(), get(), get(), get(), get(), get(), get(), IdempotentCreateExecutor(get()))
    }
    factory { ExportDesignSystemUseCase(get(), get(), get(), get(), get(), get()) }
}

private val configurationJson = Json { ignoreUnknownKeys = false }

/** Профиль цвета и палитра темы из `tenant.json`; проверяются до транзакции импорта. */
@Suppress("ReturnCount")
private fun archivedDetails(tenant: ParsedArchiveTenant): DsResult<Pair<ColorConfiguration, ArchivedTenantPalette?>> {
    val configuration = try {
        tenant.colorConfiguration?.let {
            configurationJson.decodeFromJsonElement(ColorConfigurationDto.serializer(), it).toDomain()
        } ?: ColorConfiguration()
    } catch (failure: SerializationException) {
        return invalidTenantFile(tenant, "colorConfiguration: ${failure.message}")
    } catch (failure: IllegalArgumentException) {
        return invalidTenantFile(tenant, "colorConfiguration: ${failure.message}")
    }
    val palette: ArchivedTenantPalette? = tenant.palette?.let { element ->
        ArchivedPaletteCodec.parse(element, tenant.definitions.mapTo(hashSetOf()) { it.name.lowercase() })
            .getOrElse { return invalidTenantFile(tenant, it.message.orEmpty()) }
    }
    return DsResult.Success(configuration to palette)
}

/** Вход создания темы из архива. */
private fun archivedTenant(
    systemId: UUID,
    tenant: ParsedArchiveTenant,
    ids: Map<String, UUID>,
): DsResult<CreateTenant> {
    val (configuration, palette) = when (val details = archivedDetails(tenant)) {
        is DsResult.Failure -> return details
        is DsResult.Success -> details.value
    }
    val flags = mutableMapOf<TenantValueKey, ArchivedValueFlags>()
    val stored = mutableMapOf<TenantValueKey, JsonElement>()
    val inputs = tenant.values.map { value ->
        val key = TenantValueKey(
            requireNotNull(ids[value.name.lowercase()]) { "Definition ${value.name} is missing" },
            requireNotNull(ThemeTokenPlatform.fromWire(value.platform)),
            ThemeTokenMode.fromWire(value.mode),
        )
        if (value.overridden || value.detached) flags[key] = ArchivedValueFlags(value.overridden, value.detached)
        value.stored?.let { stored[key] = it }
        TenantTokenValueInput(key.tokenId, key.platform, key.mode, null, value.value, 0)
    }
    return DsResult.Success(
        CreateTenant(
            systemId,
            tenant.name,
            tenant.description,
            configuration,
            inputs,
            ArchivedTenantInput(palette, ids, flags, stored),
        ),
    )
}

private fun invalidTenantFile(tenant: ParsedArchiveTenant, message: String) = DsResult.Failure(
    DsFailure.InvalidRequest(
        "THEME_ARCHIVE_INVALID",
        details = mapOf("path" to tenant.tenantFile),
        message = "${tenant.tenantFile}: $message",
    ),
)

/** Переводит адрес значения `tokenId:platform:mode` в путь файла архива и ключ токена. */
private fun archiveFailure(failure: DsFailure, tenant: ParsedArchiveTenant, ids: Map<String, UUID>): DsFailure {
    if (failure !is DsFailure.InvalidRequest) return failure
    val source = tenant.values.firstOrNull {
        "${ids[it.name.lowercase()]}:${it.platform}:${it.mode.orEmpty()}" == failure.details["address"]
    } ?: return failure.copy(
        details = failure.details + mapOf("path" to tenant.directory),
        message = "${tenant.directory}: ${failure.message ?: failure.code}",
    )
    // Отказ значения из `stored` относится к `tenant.json`, отказ выбранного значения файла — к файлу значений.
    val path = if (failure.details["source"] == "stored") tenant.tenantFile else source.path
    return failure.copy(
        details = failure.details + mapOf(
            "address" to "$path:${source.key}",
            "path" to path,
            "token" to source.key,
        ),
        message = "$path: ${source.key}: ${failure.message ?: failure.code}",
    )
}
