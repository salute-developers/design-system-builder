package com.dsbuilder.ds.app

import com.dsbuilder.ds.components.application.IconAssetStorage
import com.dsbuilder.ds.components.application.PluginBuildStorage
import com.dsbuilder.ds.components.data.GeneratedDesignSystemComponentInitializer
import com.dsbuilder.ds.components.domain.PreviewPluginPlatform
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import io.ktor.server.application.Application
import org.koin.dsl.module

/**
 * Стенд узких тестов с искусственным неполным каталогом. Полный Compose-сид требует настоящего Core,
 * поэтому эти сценарии явно подменяют только начальное заполнение; production-сценарий проверяется отдельно.
 */
internal fun Application.partialCatalogModule(
    configuration: DsServiceConfiguration = DsServiceConfiguration.fromEnvironment(),
    pluginStorages: Map<PreviewPluginPlatform, PluginBuildStorage> = emptyMap(),
    iconStorage: IconAssetStorage? = null,
) = module(
    configuration,
    pluginStorages,
    iconStorage,
    dependencyOverrides = partialCatalogOverrides(),
)

/** Подмена только исходного заполнения для составных тестовых точек входа с искусственным каталогом. */
internal fun partialCatalogOverrides() = listOf(
    module {
        single<DesignSystemComponentInitializer> { GeneratedDesignSystemComponentInitializer() }
    },
)
