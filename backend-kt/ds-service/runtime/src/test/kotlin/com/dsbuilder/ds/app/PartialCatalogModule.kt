package com.dsbuilder.ds.app

import com.dsbuilder.ds.components.application.IconAssetStorage
import com.dsbuilder.ds.components.application.PluginBuildStorage
import com.dsbuilder.ds.components.data.GeneratedDesignSystemComponentInitializer
import com.dsbuilder.ds.components.domain.PreviewPluginPlatform
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.designsystems.application.CreationProjectRole
import io.ktor.server.application.Application
import org.koin.dsl.module

/**
 * Стенд узких тестов с искусственным неполным каталогом. Полный Compose-сид требует настоящего Core,
 * поэтому эти сценарии подменяют начальное заполнение и внешний сервис проектных ролей.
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
        single { CreationProjectRole { _, _, _, _ -> "owner" } }
        single<DesignSystemComponentInitializer> { GeneratedDesignSystemComponentInitializer() }
    },
)
