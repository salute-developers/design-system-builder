package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.designsystems.application.ImportDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ImportedThemeCreator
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
                is DsResult.Failure -> result
                is DsResult.Success -> DsResult.Success(result.value.id)
            }
        }
    }
    factory { ImportDesignSystemUseCase(get(), get(), get(), get(), get(), get(), IdempotentCreateExecutor(get())) }
}
