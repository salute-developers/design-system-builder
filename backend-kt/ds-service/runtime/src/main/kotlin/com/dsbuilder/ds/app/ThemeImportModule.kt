package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.designsystems.application.ImportDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ImportedThemeCreator
import com.dsbuilder.ds.designsystems.application.ImportedTokenValue
import com.dsbuilder.ds.designsystems.application.ThemeArchiveReader
import com.dsbuilder.ds.designsystems.data.imports.ZipThemeArchiveReader
import com.dsbuilder.ds.themes.application.CreateTenant
import com.dsbuilder.ds.themes.application.CreateTenantUseCase
import com.dsbuilder.ds.themes.domain.ColorConfiguration
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import com.dsbuilder.ds.themes.domain.ThemeTokenMode
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import org.koin.dsl.module

/** Связывает модули системы и темы через порт импорта без зависимостей между фичами. */
val themeImportModule = module {
    single<ThemeArchiveReader> { ZipThemeArchiveReader() }
    factory<ImportedThemeCreator> {
        val create = get<CreateTenantUseCase>()
        ImportedThemeCreator { context, systemId, name, values, ids ->
            val inputs = values.map { value ->
                TenantTokenValueInput(
                    requireNotNull(ids[value.name]),
                    requireNotNull(ThemeTokenPlatform.fromWire(value.platform)),
                    ThemeTokenMode.fromWire(value.mode),
                    null,
                    value.value,
                    0,
                )
            }
            when (
                val result = create.createInTransaction(
                    context,
                    CreateTenant(systemId, name, null, ColorConfiguration(), inputs),
                )
            ) {
                is DsResult.Failure -> DsResult.Failure(archiveFailure(result.error, values, ids))
                is DsResult.Success -> DsResult.Success(result.value.id)
            }
        }
    }
    factory { ImportDesignSystemUseCase(get(), get(), get(), get(), get(), get(), IdempotentCreateExecutor(get())) }
}

private fun archiveFailure(
    failure: DsFailure,
    values: List<ImportedTokenValue>,
    ids: Map<String, java.util.UUID>,
): DsFailure {
    if (failure !is DsFailure.InvalidRequest) return failure
    val source = values.firstOrNull {
        "${ids[it.name]}:${it.platform}:${it.mode.orEmpty()}" == failure.details["address"]
    } ?: return failure
    return failure.copy(
        details = failure.details + mapOf(
            "address" to "${source.path}:${source.key}",
            "path" to source.path,
            "token" to source.key,
        ),
        message = "${source.path}: ${source.key}: ${failure.message ?: failure.code}",
    )
}
