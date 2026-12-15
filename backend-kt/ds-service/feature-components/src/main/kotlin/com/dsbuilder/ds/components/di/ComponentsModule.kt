package com.dsbuilder.ds.components.di

import com.dsbuilder.ds.components.application.ApiMetaRepository
import com.dsbuilder.ds.components.application.ComponentConfigRepository
import com.dsbuilder.ds.components.application.ComponentDependencyRepository
import com.dsbuilder.ds.components.application.ComponentRepository
import com.dsbuilder.ds.components.application.ComponentReuseConfigRepository
import com.dsbuilder.ds.components.application.ComponentTemplateRepository
import com.dsbuilder.ds.components.application.ComponentWebAdapterRepository
import com.dsbuilder.ds.components.application.CoreProblemRepairRepository
import com.dsbuilder.ds.components.application.CreateComponentDependencyUseCase
import com.dsbuilder.ds.components.application.CreateComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.CreateComponentUseCase
import com.dsbuilder.ds.components.application.CreateDesignSystemComponentUseCase
import com.dsbuilder.ds.components.application.DeleteComponentDependencyUseCase
import com.dsbuilder.ds.components.application.DeleteComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.DeleteComponentUseCase
import com.dsbuilder.ds.components.application.DeleteDesignSystemComponentUseCase
import com.dsbuilder.ds.components.application.DesignSystemComponentRepository
import com.dsbuilder.ds.components.application.ExportComponentConfigUseCase
import com.dsbuilder.ds.components.application.GetActivePluginBuildUseCase
import com.dsbuilder.ds.components.application.GetComponentConfigUseCase
import com.dsbuilder.ds.components.application.GetComponentDependenciesWithReuseConfigUseCase
import com.dsbuilder.ds.components.application.GetComponentDependencyUseCase
import com.dsbuilder.ds.components.application.GetComponentPropertiesWithPlatformParamsUseCase
import com.dsbuilder.ds.components.application.GetComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.GetComponentUseCase
import com.dsbuilder.ds.components.application.GetComponentWebAdapterUseCase
import com.dsbuilder.ds.components.application.GetCoreCompatibilityUseCase
import com.dsbuilder.ds.components.application.GetCorePreviewUseCase
import com.dsbuilder.ds.components.application.GetDesignSystemComponentUseCase
import com.dsbuilder.ds.components.application.GetIconCatalogUseCase
import com.dsbuilder.ds.components.application.IconCatalogRepository
import com.dsbuilder.ds.components.application.IconUsageReader
import com.dsbuilder.ds.components.application.ImportApiMetaUseCase
import com.dsbuilder.ds.components.application.ImportComponentConfigUseCase
import com.dsbuilder.ds.components.application.ListComponentDependenciesUseCase
import com.dsbuilder.ds.components.application.ListComponentPropertiesUseCase
import com.dsbuilder.ds.components.application.ListComponentReuseConfigsByDependencyUseCase
import com.dsbuilder.ds.components.application.ListComponentReuseConfigsUseCase
import com.dsbuilder.ds.components.application.ListComponentTemplatesUseCase
import com.dsbuilder.ds.components.application.ListComponentVariationsUseCase
import com.dsbuilder.ds.components.application.ListComponentsUseCase
import com.dsbuilder.ds.components.application.ListDependenciesByComponentUseCase
import com.dsbuilder.ds.components.application.ListDesignSystemComponentsUseCase
import com.dsbuilder.ds.components.application.PluginBuildRepository
import com.dsbuilder.ds.components.application.PublishIconCatalogUseCase
import com.dsbuilder.ds.components.application.PublishPluginBuildUseCase
import com.dsbuilder.ds.components.application.RepairCoreProblemUseCase
import com.dsbuilder.ds.components.application.UpdateComponentDependencyUseCase
import com.dsbuilder.ds.components.application.UpdateComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.UpdateComponentUseCase
import com.dsbuilder.ds.components.data.AppearanceEditorValueOperations
import com.dsbuilder.ds.components.data.ExposedApiMetaRepository
import com.dsbuilder.ds.components.data.ExposedCompatibilityChecker
import com.dsbuilder.ds.components.data.ExposedComponentConfigRepository
import com.dsbuilder.ds.components.data.ExposedComponentDependencyRepository
import com.dsbuilder.ds.components.data.ExposedComponentRepository
import com.dsbuilder.ds.components.data.ExposedComponentReuseConfigRepository
import com.dsbuilder.ds.components.data.ExposedComponentTemplateRepository
import com.dsbuilder.ds.components.data.ExposedComponentWebAdapterRepository
import com.dsbuilder.ds.components.data.ExposedCoreSettingsRepository
import com.dsbuilder.ds.components.data.ExposedDesignSystemComponentRepository
import com.dsbuilder.ds.components.data.ExposedIconCatalogRepository
import com.dsbuilder.ds.components.data.ExposedIconUsageReader
import com.dsbuilder.ds.components.data.ExposedPluginBuildRepository
import com.dsbuilder.ds.components.data.GeneratedDesignSystemComponentInitializer
import com.dsbuilder.ds.components.data.componentDraftChangeHandlers
import com.dsbuilder.ds.core.application.CompatibilityChecker
import com.dsbuilder.ds.core.application.CoreContextResolver
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.core.application.DraftChangeHandler
import com.dsbuilder.ds.core.data.ExposedCoreContextResolver
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** Dependency bindings owned by the component feature. */
val componentsModule = module {
    componentDraftChangeHandlers().forEach { handler ->
        single<DraftChangeHandler>(named(handler.entityType)) { handler }
    }
    single { com.dsbuilder.ds.components.data.ComposeComponentSeedResource() }
    single {
        com.dsbuilder.ds.components.data.ExposedComposeSeedCatalog(
            get(named("composeSeedCoreChannel")),
            get(),
            get(named("webSeedCoreChannel")),
        )
    }
    single<com.dsbuilder.ds.core.application.ComposeSeedCatalog> {
        get<com.dsbuilder.ds.components.data.ExposedComposeSeedCatalog>()
    }
    single { GeneratedDesignSystemComponentInitializer() }
    single<DesignSystemComponentInitializer> {
        com.dsbuilder.ds.components.data.BaselineDesignSystemComponentInitializer(
            get(),
            get(),
        )
    }
    single<ComponentTemplateRepository> { ExposedComponentTemplateRepository(get(), get()) }
    single<ComponentRepository> { ExposedComponentRepository() }
    single<ComponentConfigRepository> { ExposedComponentConfigRepository(get()) }
    factory { RepairCoreProblemUseCase(get(), get(), get()) }
    single<CoreProblemRepairRepository> {
        val values = AppearanceEditorValueOperations(get())
        CoreProblemRepairRepository { project, admin, command -> values.repairValue(project, admin, command) }
    }
    single<CoreContextResolver> { ExposedCoreContextResolver() }
    factory { GetCorePreviewUseCase(get(), get(), get(), get(), get()) }
    factory { GetCoreCompatibilityUseCase(get(), get(), get()) }
    factory { com.dsbuilder.ds.components.application.ReadCoreSettingsUseCase(get(), get(), get()) }
    single<com.dsbuilder.ds.components.application.CoreSettingsRepository> { ExposedCoreSettingsRepository() }
    factory { com.dsbuilder.ds.components.application.ListCoreReleasesUseCase(get(), get(), get()) }
    factory { com.dsbuilder.ds.components.application.SelectCoreReleaseUseCase(get(), get(), get(), get()) }
    single<CompatibilityChecker> { ExposedCompatibilityChecker() }
    single<ApiMetaRepository> { ExposedApiMetaRepository() }
    single<PluginBuildRepository> { ExposedPluginBuildRepository() }
    single<IconCatalogRepository> { ExposedIconCatalogRepository() }
    single<IconUsageReader> { ExposedIconUsageReader() }
    factory { PublishIconCatalogUseCase(get(), get(), get(), get(), get()) }
    factory { GetIconCatalogUseCase(get(), get(), get()) }
    factory { PublishPluginBuildUseCase(get(), get(), get(), get(), get(), get()) }
    factory { GetActivePluginBuildUseCase(get(), get(), get()) }
    single<ComponentWebAdapterRepository> { ExposedComponentWebAdapterRepository() }
    single<DesignSystemComponentRepository> { ExposedDesignSystemComponentRepository() }
    single<ComponentDependencyRepository> { ExposedComponentDependencyRepository() }
    single<ComponentReuseConfigRepository> { ExposedComponentReuseConfigRepository() }
    factory { ListComponentsUseCase(get(), get(), get()) }
    factory { GetComponentUseCase(get(), get(), get()) }
    factory { CreateComponentUseCase(get(), get(), get(), get()) }
    factory { UpdateComponentUseCase(get(), get(), get()) }
    factory { DeleteComponentUseCase(get(), get(), get()) }
    factory { ListComponentVariationsUseCase(get(), get(), get()) }
    factory { ListComponentPropertiesUseCase(get(), get(), get()) }
    factory { ListDependenciesByComponentUseCase(get(), get(), get()) }
    factory { GetComponentPropertiesWithPlatformParamsUseCase(get(), get(), get(), get(), get()) }
    factory { GetComponentDependenciesWithReuseConfigUseCase(get(), get(), get(), get(), get()) }
    factory { ListDesignSystemComponentsUseCase(get(), get(), get()) }
    factory { GetDesignSystemComponentUseCase(get(), get(), get()) }
    factory { CreateDesignSystemComponentUseCase(get(), get(), get(), get(), get()) }
    factory { ListComponentTemplatesUseCase(get(), get(), get()) }
    factory { DeleteDesignSystemComponentUseCase(get(), get(), get()) }
    factory { ListComponentDependenciesUseCase(get(), get(), get()) }
    factory { GetComponentDependencyUseCase(get(), get(), get()) }
    factory { CreateComponentDependencyUseCase(get(), get(), get(), get()) }
    factory { UpdateComponentDependencyUseCase(get(), get(), get()) }
    factory { DeleteComponentDependencyUseCase(get(), get(), get()) }
    factory { ListComponentReuseConfigsUseCase(get(), get(), get()) }
    factory { GetComponentReuseConfigUseCase(get(), get(), get()) }
    factory { ListComponentReuseConfigsByDependencyUseCase(get(), get(), get()) }
    factory { CreateComponentReuseConfigUseCase(get(), get(), get(), get()) }
    factory { UpdateComponentReuseConfigUseCase(get(), get(), get()) }
    factory { DeleteComponentReuseConfigUseCase(get(), get(), get()) }
    factory { GetComponentConfigUseCase(get(), get(), get()) }
    factory { ExportComponentConfigUseCase(get(), get(), get()) }
    factory { ImportComponentConfigUseCase(get(), get(), get(), get()) }
    factory { ImportApiMetaUseCase(get(), get(), get(), get()) }
    factory { GetComponentWebAdapterUseCase(get(), get(), get()) }
}
