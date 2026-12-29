package com.dsbuilder.ds.app

import com.dsbuilder.authorization.AuthorizationPolicyLoader
import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.components.application.AddAppearanceAxisUseCase
import com.dsbuilder.ds.components.application.AddAppearanceAxisValueUseCase
import com.dsbuilder.ds.components.application.AddStyleCombinationMemberUseCase
import com.dsbuilder.ds.components.application.CreateAppearanceConfigurationUseCase
import com.dsbuilder.ds.components.application.CreateAppearanceUseCase
import com.dsbuilder.ds.components.application.CreateAppearanceVariationUseCase
import com.dsbuilder.ds.components.application.CreateAppearanceVariationValueUseCase
import com.dsbuilder.ds.components.application.CreateComponentDependencyUseCase
import com.dsbuilder.ds.components.application.CreateComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.CreateComponentUseCase
import com.dsbuilder.ds.components.application.CreateDesignSystemComponentUseCase
import com.dsbuilder.ds.components.application.CreateInvariantPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.CreateInvariantPropertyValueUseCase
import com.dsbuilder.ds.components.application.CreatePropertyPlatformParamUseCase
import com.dsbuilder.ds.components.application.CreatePropertyUseCase
import com.dsbuilder.ds.components.application.CreatePropertyVariationUseCase
import com.dsbuilder.ds.components.application.CreateStateUseCase
import com.dsbuilder.ds.components.application.CreateStyleCombinationMemberUseCase
import com.dsbuilder.ds.components.application.CreateStyleCombinationUseCase
import com.dsbuilder.ds.components.application.CreateStyleUseCase
import com.dsbuilder.ds.components.application.CreateVariationPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.CreateVariationPropertyValueUseCase
import com.dsbuilder.ds.components.application.CreateVariationUseCase
import com.dsbuilder.ds.components.application.DeleteAppearanceUseCase
import com.dsbuilder.ds.components.application.DeleteAppearanceVariationUseCase
import com.dsbuilder.ds.components.application.DeleteAppearanceVariationValueUseCase
import com.dsbuilder.ds.components.application.DeleteComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.DeleteDesignSystemComponentUseCase
import com.dsbuilder.ds.components.application.DeleteInvariantPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.DeleteInvariantPropertyValueUseCase
import com.dsbuilder.ds.components.application.DeleteStyleCombinationMemberUseCase
import com.dsbuilder.ds.components.application.DeleteStyleCombinationUseCase
import com.dsbuilder.ds.components.application.DeleteStyleUseCase
import com.dsbuilder.ds.components.application.DeleteVariationPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.DeleteVariationPropertyValueUseCase
import com.dsbuilder.ds.components.application.DuplicateAppearanceConfigurationUseCase
import com.dsbuilder.ds.components.application.ExportComponentConfigUseCase
import com.dsbuilder.ds.components.application.GetActivePluginBuildUseCase
import com.dsbuilder.ds.components.application.GetAppearanceEditorModelUseCase
import com.dsbuilder.ds.components.application.GetAppearanceUseCase
import com.dsbuilder.ds.components.application.GetAppearanceVariationUseCase
import com.dsbuilder.ds.components.application.GetAppearanceVariationValueUseCase
import com.dsbuilder.ds.components.application.GetComponentConfigUseCase
import com.dsbuilder.ds.components.application.GetComponentDependenciesWithReuseConfigUseCase
import com.dsbuilder.ds.components.application.GetComponentDependencyUseCase
import com.dsbuilder.ds.components.application.GetComponentEditorBundleUseCase
import com.dsbuilder.ds.components.application.GetComponentPropertiesWithPlatformParamsUseCase
import com.dsbuilder.ds.components.application.GetComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.GetComponentTokenReferencesUseCase
import com.dsbuilder.ds.components.application.GetComponentUseCase
import com.dsbuilder.ds.components.application.GetComponentWebAdapterUseCase
import com.dsbuilder.ds.components.application.GetCoreCompatibilityUseCase
import com.dsbuilder.ds.components.application.GetCorePreviewUseCase
import com.dsbuilder.ds.components.application.GetDesignSystemComponentUseCase
import com.dsbuilder.ds.components.application.GetIconCatalogUseCase
import com.dsbuilder.ds.components.application.GetInvariantPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.GetInvariantPropertyValueUseCase
import com.dsbuilder.ds.components.application.GetPropertyPlatformParamUseCase
import com.dsbuilder.ds.components.application.GetPropertyUseCase
import com.dsbuilder.ds.components.application.GetPropertyVariationUseCase
import com.dsbuilder.ds.components.application.GetResolvedComponentPropertiesUseCase
import com.dsbuilder.ds.components.application.GetStateImpactUseCase
import com.dsbuilder.ds.components.application.GetStateSetUseCase
import com.dsbuilder.ds.components.application.GetStateUseCase
import com.dsbuilder.ds.components.application.GetStyleCombinationMemberUseCase
import com.dsbuilder.ds.components.application.GetStyleCombinationUseCase
import com.dsbuilder.ds.components.application.GetStyleUseCase
import com.dsbuilder.ds.components.application.GetVariationPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.GetVariationPropertyValueUseCase
import com.dsbuilder.ds.components.application.GetVariationUseCase
import com.dsbuilder.ds.components.application.IconAssetStorage
import com.dsbuilder.ds.components.application.ImportApiMetaUseCase
import com.dsbuilder.ds.components.application.ImportComponentConfigUseCase
import com.dsbuilder.ds.components.application.ListAppearanceVariationAxesUseCase
import com.dsbuilder.ds.components.application.ListAppearanceVariationValuesUseCase
import com.dsbuilder.ds.components.application.ListAppearanceVariationsUseCase
import com.dsbuilder.ds.components.application.ListAppearancesUseCase
import com.dsbuilder.ds.components.application.ListComponentConfigurationsUseCase
import com.dsbuilder.ds.components.application.ListComponentDependenciesUseCase
import com.dsbuilder.ds.components.application.ListComponentPropertiesUseCase
import com.dsbuilder.ds.components.application.ListComponentReuseConfigsByDependencyUseCase
import com.dsbuilder.ds.components.application.ListComponentReuseConfigsUseCase
import com.dsbuilder.ds.components.application.ListComponentTemplatesUseCase
import com.dsbuilder.ds.components.application.ListComponentVariationsUseCase
import com.dsbuilder.ds.components.application.ListComponentsUseCase
import com.dsbuilder.ds.components.application.ListDependenciesByComponentUseCase
import com.dsbuilder.ds.components.application.ListInvariantPlatformParamAdjustmentsUseCase
import com.dsbuilder.ds.components.application.ListInvariantPropertyValuesByComponentAndDesignSystemUseCase
import com.dsbuilder.ds.components.application.ListInvariantPropertyValuesUseCase
import com.dsbuilder.ds.components.application.ListMembersByStyleCombinationUseCase
import com.dsbuilder.ds.components.application.ListPropertiesUseCase
import com.dsbuilder.ds.components.application.ListPropertyPlatformParamsUseCase
import com.dsbuilder.ds.components.application.ListPropertyVariationsUseCase
import com.dsbuilder.ds.components.application.ListStateSetsUseCase
import com.dsbuilder.ds.components.application.ListStatesUseCase
import com.dsbuilder.ds.components.application.ListStyleCombinationMembersUseCase
import com.dsbuilder.ds.components.application.ListStyleCombinationsUseCase
import com.dsbuilder.ds.components.application.ListStylesByVariationAndDesignSystemUseCase
import com.dsbuilder.ds.components.application.ListStylesUseCase
import com.dsbuilder.ds.components.application.ListVariationPlatformParamAdjustmentsUseCase
import com.dsbuilder.ds.components.application.ListVariationPropertiesUseCase
import com.dsbuilder.ds.components.application.ListVariationPropertyValuesByAppearanceUseCase
import com.dsbuilder.ds.components.application.ListVariationPropertyValuesByStyleUseCase
import com.dsbuilder.ds.components.application.ListVariationPropertyValuesUseCase
import com.dsbuilder.ds.components.application.ListVariationStylesUseCase
import com.dsbuilder.ds.components.application.ListVariationsUseCase
import com.dsbuilder.ds.components.application.PluginBuildStorage
import com.dsbuilder.ds.components.application.PluginBuildStorages
import com.dsbuilder.ds.components.application.PublishIconCatalogUseCase
import com.dsbuilder.ds.components.application.PublishPluginBuildUseCase
import com.dsbuilder.ds.components.application.RemoveAppearanceAxisUseCase
import com.dsbuilder.ds.components.application.RemoveAppearanceAxisValueUseCase
import com.dsbuilder.ds.components.application.RemoveAppearancePropertyValueUseCase
import com.dsbuilder.ds.components.application.ReorderAppearanceAxesUseCase
import com.dsbuilder.ds.components.application.ReorderAppearanceAxisValuesUseCase
import com.dsbuilder.ds.components.application.ReorderAppearanceStatesUseCase
import com.dsbuilder.ds.components.application.RepairCoreProblemUseCase
import com.dsbuilder.ds.components.application.ResolveStateSetUseCase
import com.dsbuilder.ds.components.application.SetAppearancePropertyValueUseCase
import com.dsbuilder.ds.components.application.UpdateAppearanceUseCase
import com.dsbuilder.ds.components.application.UpdateAppearanceVariationUseCase
import com.dsbuilder.ds.components.application.UpdateAppearanceVariationValueUseCase
import com.dsbuilder.ds.components.application.UpdateComponentDependencyUseCase
import com.dsbuilder.ds.components.application.UpdateComponentReuseConfigUseCase
import com.dsbuilder.ds.components.application.UpdateComponentUseCase
import com.dsbuilder.ds.components.application.UpdateInvariantPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.UpdateInvariantPropertyValueUseCase
import com.dsbuilder.ds.components.application.UpdatePropertyPlatformParamUseCase
import com.dsbuilder.ds.components.application.UpdatePropertyUseCase
import com.dsbuilder.ds.components.application.UpdateStateUseCase
import com.dsbuilder.ds.components.application.UpdateStyleCombinationUseCase
import com.dsbuilder.ds.components.application.UpdateStyleUseCase
import com.dsbuilder.ds.components.application.UpdateVariationPlatformParamAdjustmentUseCase
import com.dsbuilder.ds.components.application.UpdateVariationPropertyValueUseCase
import com.dsbuilder.ds.components.application.UpdateVariationUseCase
import com.dsbuilder.ds.components.di.componentModelModule
import com.dsbuilder.ds.components.di.componentsModule
import com.dsbuilder.ds.components.di.previewPublicationModule
import com.dsbuilder.ds.components.domain.PreviewPluginPlatform
import com.dsbuilder.ds.components.presentation.activePluginBuildRoutes
import com.dsbuilder.ds.components.presentation.apiMetaImportRoutes
import com.dsbuilder.ds.components.presentation.appearanceEditorRoutes
import com.dsbuilder.ds.components.presentation.appearanceRoutes
import com.dsbuilder.ds.components.presentation.appearanceVariationRoutes
import com.dsbuilder.ds.components.presentation.appearanceVariationValueRoutes
import com.dsbuilder.ds.components.presentation.componentConfigRoutes
import com.dsbuilder.ds.components.presentation.componentDependencyRoutes
import com.dsbuilder.ds.components.presentation.componentEditorBundleRoutes
import com.dsbuilder.ds.components.presentation.componentReuseConfigRoutes
import com.dsbuilder.ds.components.presentation.componentRoutes
import com.dsbuilder.ds.components.presentation.componentTemplateRoutes
import com.dsbuilder.ds.components.presentation.coreCompatibilityRoutes
import com.dsbuilder.ds.components.presentation.coreComponentCatalogRoutes
import com.dsbuilder.ds.components.presentation.coreComponentReadRoutes
import com.dsbuilder.ds.components.presentation.coreDependencyReadRoutes
import com.dsbuilder.ds.components.presentation.corePlatformParamReadRoutes
import com.dsbuilder.ds.components.presentation.corePreviewRoutes
import com.dsbuilder.ds.components.presentation.coreProblemRepairRoutes
import com.dsbuilder.ds.components.presentation.corePropertyReadRoutes
import com.dsbuilder.ds.components.presentation.coreSettingsRoutes
import com.dsbuilder.ds.components.presentation.coreStateReadRoutes
import com.dsbuilder.ds.components.presentation.designSystemComponentRoutes
import com.dsbuilder.ds.components.presentation.iconCatalogPublishRoutes
import com.dsbuilder.ds.components.presentation.iconCatalogReadRoutes
import com.dsbuilder.ds.components.presentation.invariantPlatformParamAdjustmentRoutes
import com.dsbuilder.ds.components.presentation.invariantPropertyValueRoutes
import com.dsbuilder.ds.components.presentation.pluginBuildPublishRoutes
import com.dsbuilder.ds.components.presentation.propertyPlatformParamRoutes
import com.dsbuilder.ds.components.presentation.propertyRoutes
import com.dsbuilder.ds.components.presentation.propertyVariationRoutes
import com.dsbuilder.ds.components.presentation.stateRoutes
import com.dsbuilder.ds.components.presentation.stateSetRoutes
import com.dsbuilder.ds.components.presentation.styleCombinationMemberRoutes
import com.dsbuilder.ds.components.presentation.styleCombinationRoutes
import com.dsbuilder.ds.components.presentation.styleRoutes
import com.dsbuilder.ds.components.presentation.variationPlatformParamAdjustmentRoutes
import com.dsbuilder.ds.components.presentation.variationPropertyValueRoutes
import com.dsbuilder.ds.components.presentation.variationRoutes
import com.dsbuilder.ds.core.application.BaselineSeedScope
import com.dsbuilder.ds.core.application.Clock
import com.dsbuilder.ds.core.application.DraftInvalidationStream
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.EntityEditStateRepository
import com.dsbuilder.ds.core.application.IdGenerator
import com.dsbuilder.ds.core.application.IdempotentReplayException
import com.dsbuilder.ds.core.application.IdempotentRequestRepository
import com.dsbuilder.ds.core.application.PublicationTransactionRunner
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.UniqueKeyLockRepository
import com.dsbuilder.ds.core.data.ExposedBaselineSeedScope
import com.dsbuilder.ds.core.data.ExposedEntityEditStateRepository
import com.dsbuilder.ds.core.data.ExposedIdempotentRequestRepository
import com.dsbuilder.ds.core.data.ExposedPublicationTransactionRunner
import com.dsbuilder.ds.core.data.ExposedTransactionRunner
import com.dsbuilder.ds.core.data.PostgresDatabasePool
import com.dsbuilder.ds.core.data.PostgresDraftInvalidationStream
import com.dsbuilder.ds.core.data.PostgresTransactionFailureMapper
import com.dsbuilder.ds.core.data.PostgresUniqueKeyLockRepository
import com.dsbuilder.ds.core.presentation.ErrorResponse
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.installLegacyValidationError
import com.dsbuilder.ds.core.presentation.markDsFailureOutcome
import com.dsbuilder.ds.core.presentation.respondIdempotentReplay
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemVersionUseCase
import com.dsbuilder.ds.designsystems.application.DeleteDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.GetDesignSystemDraftCursorUseCase
import com.dsbuilder.ds.designsystems.application.GetDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.GetDesignSystemVersionUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentStylesUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentsUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemTokensUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemsUseCase
import com.dsbuilder.ds.designsystems.application.ListDraftChangesUseCase
import com.dsbuilder.ds.designsystems.application.ListVersionsByDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.RevertDraftChangeUseCase
import com.dsbuilder.ds.designsystems.application.RevertDraftChangesUseCase
import com.dsbuilder.ds.designsystems.application.UpdateDesignSystemUseCase
import com.dsbuilder.ds.designsystems.di.designSystemPublicationSyncModule
import com.dsbuilder.ds.designsystems.di.designSystemsModule
import com.dsbuilder.ds.designsystems.presentation.designDocumentRoutes
import com.dsbuilder.ds.designsystems.presentation.designSystemChangeRoutes
import com.dsbuilder.ds.designsystems.presentation.designSystemRoutes
import com.dsbuilder.ds.designsystems.presentation.designSystemTransferRoutes
import com.dsbuilder.ds.designsystems.presentation.designSystemVersionRoutes
import com.dsbuilder.ds.designsystems.presentation.draftInvalidationRoutes
import com.dsbuilder.ds.designsystems.presentation.themeImportRoutes
import com.dsbuilder.ds.themes.application.CreateTenantUseCase
import com.dsbuilder.ds.themes.application.DeleteTenantUseCase
import com.dsbuilder.ds.themes.application.DuplicateTenantUseCase
import com.dsbuilder.ds.themes.application.GetTenantTokenValuesUseCase
import com.dsbuilder.ds.themes.application.GetTenantUseCase
import com.dsbuilder.ds.themes.application.ListTenantsUseCase
import com.dsbuilder.ds.themes.application.SaveTenantTokenValuesUseCase
import com.dsbuilder.ds.themes.application.UpdateTenantUseCase
import com.dsbuilder.ds.themes.application.colortokens.ColorTokenUseCases
import com.dsbuilder.ds.themes.application.colortokens.GetColorTokenUsagesUseCase
import com.dsbuilder.ds.themes.application.palette.TenantPaletteUseCases
import com.dsbuilder.ds.themes.application.sizetokens.SizeTokenUseCases
import com.dsbuilder.ds.themes.application.tokengroups.TokenGroupUseCases
import com.dsbuilder.ds.themes.application.typography.TypographyStyleUseCases
import com.dsbuilder.ds.themes.di.themesModule
import com.dsbuilder.ds.themes.presentation.colortokens.colorTokenRoutes
import com.dsbuilder.ds.themes.presentation.colortokens.colorTokenUsagesRoute
import com.dsbuilder.ds.themes.presentation.palette.tenantPaletteRoutes
import com.dsbuilder.ds.themes.presentation.sizetokens.sizeTokenRoutes
import com.dsbuilder.ds.themes.presentation.tenantRoutes
import com.dsbuilder.ds.themes.presentation.tokengroups.tokenGroupRoutes
import com.dsbuilder.ds.themes.presentation.typography.typographyStyleRoutes
import com.dsbuilder.ds.tokens.application.CreatePaletteEntryUseCase
import com.dsbuilder.ds.tokens.application.CreateTokenUseCase
import com.dsbuilder.ds.tokens.application.CreateTokenValueUseCase
import com.dsbuilder.ds.tokens.application.DeletePaletteEntryUseCase
import com.dsbuilder.ds.tokens.application.DeleteTokenUseCase
import com.dsbuilder.ds.tokens.application.DeleteTokenValueUseCase
import com.dsbuilder.ds.tokens.application.GetPaletteEntryUseCase
import com.dsbuilder.ds.tokens.application.GetTokenUseCase
import com.dsbuilder.ds.tokens.application.GetTokenValueUseCase
import com.dsbuilder.ds.tokens.application.GetTokenValuesUseCase
import com.dsbuilder.ds.tokens.application.ListPaletteByTypeUseCase
import com.dsbuilder.ds.tokens.application.ListPaletteUseCase
import com.dsbuilder.ds.tokens.application.ListTokenValuesUseCase
import com.dsbuilder.ds.tokens.application.UpdatePaletteEntryUseCase
import com.dsbuilder.ds.tokens.application.UpdateTokenUseCase
import com.dsbuilder.ds.tokens.application.UpdateTokenValueUseCase
import com.dsbuilder.ds.tokens.di.tokensModule
import com.dsbuilder.ds.tokens.presentation.paletteRoutes
import com.dsbuilder.ds.tokens.presentation.tokenRoutes
import com.dsbuilder.ds.tokens.presentation.tokenValueRoutes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.plugins.callid.CallId
import io.ktor.server.plugins.callid.callId
import io.ktor.server.plugins.callid.callIdMdc
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.doublereceive.DoubleReceive
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.plugins.statuspages.exception
import io.ktor.server.request.contentType
import io.ktor.server.request.httpMethod
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.koin.core.Koin
import org.koin.dsl.module
import org.koin.ktor.ext.getKoin
import org.koin.ktor.plugin.Koin
import org.koin.logger.slf4jLogger
import java.sql.DriverManager
import java.time.Instant
import java.util.UUID
import com.dsbuilder.ds.components.application.ListDesignSystemComponentsUseCase as ListComponentLinksUseCase

/** Installs the DS runtime and HTTP endpoints. */
fun Application.module(
    configuration: DsServiceConfiguration = DsServiceConfiguration.fromEnvironment(),
    pluginStorages: Map<PreviewPluginPlatform, PluginBuildStorage> = emptyMap(),
    iconStorage: IconAssetStorage? = null,
    dependencyOverrides: List<org.koin.core.module.Module> = emptyList(),
) {
    com.dsbuilder.ds.core.presentation.configureDsServiceEntry(this)
    val runtime = createDsRuntime(configuration)
    monitor.subscribe(ApplicationStopped) {
        runtime.close()
    }
    val json = Json {
        ignoreUnknownKeys = false
        explicitNulls = true
    }
    installDependencyGraph(configuration, runtime, pluginStorages, iconStorage, dependencyOverrides)
    installDsHttpPlugins(json, runtime.metrics)
    installDsRoutes(runtime, json)
}

/** Возвращает модули зависимостей без создания глобального Koin. */
fun dsDependencyModules(
    configuration: DsServiceConfiguration,
    runtime: DsRuntime,
    pluginStorages: Map<PreviewPluginPlatform, PluginBuildStorage> = emptyMap(),
    registerSharedPolicy: Boolean = true,
    iconStorage: IconAssetStorage? = null,
): List<org.koin.core.module.Module> = listOf(
    module {
        single { configuration }
        single(org.koin.core.qualifier.named("composeSeedCoreChannel")) { configuration.composeSeedCoreChannel }
        single(org.koin.core.qualifier.named("webSeedCoreChannel")) { configuration.webSeedCoreChannel }
        single<PluginBuildStorages> { configuration.composePreviewPlugin.createStorages(pluginStorages) }
        single<IconAssetStorage> { iconStorage ?: configuration.composePreviewPlugin.createIconStorage() }
        single { configuration.composePreviewPlugin.iconSettings() }
        single { runtime.database }
        if (registerSharedPolicy) {
            single { runtime.evaluator }
            single<com.dsbuilder.ds.designsystems.application.CreationProjectRole> {
                HttpCreationProjectRole(configuration.projectsServiceUrl, configuration.projectsInternalApiKey)
            }
        }
        single { runtime.accessPolicy }
        single<DraftInvalidationStream> { runtime.draftInvalidations }
        single<TransactionRunner> {
            ExposedTransactionRunner(
                runtime.database,
                PostgresTransactionFailureMapper(),
                runtime.databasePool::diagnosticState,
                runtime.publicReads,
            )
        }
        single<PublicationTransactionRunner> {
            ExposedPublicationTransactionRunner(runtime.databasePool, PostgresTransactionFailureMapper())
        }
        single<Clock> { Clock(Instant::now) }
        single<IdGenerator> { IdGenerator(UUID::randomUUID) }
        single<EntityEditStateRepository> { ExposedEntityEditStateRepository() }
        single<UniqueKeyLockRepository> { PostgresUniqueKeyLockRepository() }
        single<IdempotentRequestRepository> { ExposedIdempotentRequestRepository() }
        single<BaselineSeedScope> { ExposedBaselineSeedScope() }
    },
    designSystemsModule,
    designSystemPublicationSyncModule(configuration.publishSyncGatewayUri, configuration.publishSyncToken),
    themeImportModule,
    themesModule,
    tokensModule,
    componentsModule,
    configuration.composePreviewPlugin.let {
        previewPublicationModule(it.ciSubject, it.ciEnvironment, it.githubReadToken)
    },
    componentModelModule,

)

private fun Application.installDependencyGraph(
    configuration: DsServiceConfiguration,
    runtime: DsRuntime,
    pluginStorages: Map<PreviewPluginPlatform, PluginBuildStorage>,
    iconStorage: IconAssetStorage?,
    dependencyOverrides: List<org.koin.core.module.Module>,
) {
    val dependencies = dsDependencyModules(configuration, runtime, pluginStorages, iconStorage = iconStorage)
    install(Koin) {
        slf4jLogger()
        modules(dependencies + dependencyOverrides)
    }
}

/** Устанавливает HTTP-плагины один раз для исполняемого приложения. */
fun Application.installDsHttpPlugins(
    json: Json,
    metrics: DsMetrics,
    cacheJsonBody: (ApplicationCall) -> Boolean = { true },
) {
    val validationErrors = LegacyValidationErrorFactory(OpenApiDocumentResource(json).create())
    install(CallId) {
        header("X-Correlation-Id")
        verify(String::isNotBlank)
        generate { UUID.randomUUID().toString() }
        replyToHeader("X-Correlation-Id")
    }
    install(DsObservability) { this.metrics = metrics }
    install(DoubleReceive) {
        excludeFromCache { call, _ ->
            !cacheJsonBody(call) ||
                !call.request.contentType().match(ContentType.Application.Json)
        }
    }
    intercept(ApplicationCallPipeline.Setup) {
        context.installLegacyValidationError { validationErrors.invalidBody(context) }
    }
    install(CallLogging) {
        callIdMdc("correlationId")
        format { call ->
            val status = call.response.status()?.value ?: 500
            val actorType = call.dsTrustedHeaders()["X-Actor-Type"].orEmpty().jsonLogValue()
            val projectId = call.dsTrustedHeaders()["X-Project-Id"].orEmpty().jsonLogValue()
            "{\"event\":\"http_request\",\"correlationId\":\"${call.callId.orEmpty().jsonLogValue()}\"," +
                "\"method\":\"${call.request.httpMethod.value}\"," +
                "\"route\":\"${call.routeTemplate().jsonLogValue()}\"," +
                "\"permission\":\"${call.routePermission().jsonLogValue()}\"," +
                "\"outcome\":\"${call.requestOutcome().jsonLogValue()}\"," +
                "\"durationMs\":${call.requestDurationMillis()}," +
                "\"actorType\":\"$actorType\",\"projectId\":\"$projectId\",\"status\":$status}"
        }
    }
    routing {
        install(ContentNegotiation) { json(json) }
    }
    installDsErrorPages(json, validationErrors)
}

private fun Application.installDsErrorPages(json: Json, validationErrors: LegacyValidationErrorFactory) {
    val applicationLog = environment.log
    install(StatusPages) {
        exception<IdempotentReplayException> { call, cause ->
            call.respondIdempotentReplay(cause.response)
        }
        exception<NotFoundException> { call, _ ->
            call.respondText(
                json.encodeToString(ErrorResponse.serializer(), ErrorResponse("Not found")),
                ContentType.Application.Json,
                HttpStatusCode.NotFound,
            )
        }
        exception<BadRequestException> { call, cause ->
            call.markDsFailureOutcome("invalid_request")
            val error = validationErrors.fromBadRequest(call, cause)
            call.respondText(
                json.encodeToString(
                    ErrorResponse.serializer(),
                    error?.let(::ErrorResponse) ?: ErrorResponse("Invalid request"),
                ),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest,
            )
        }
        exception<Throwable> { call, cause ->
            if (cause is kotlinx.coroutines.CancellationException) throw cause
            if (call.respondThemeImportFailure(cause)) return@exception
            applicationLog.error("Unhandled request failure", cause)
            call.markDsFailureOutcome("technical_failure")
            call.respondText(
                json.encodeToString(ErrorResponse.serializer(), ErrorResponse("Internal server error")),
                ContentType.Application.Json,
                HttpStatusCode.InternalServerError,
            )
        }
    }
}

/** Регистрирует маршруты DS с необязательной закрытой диагностикой. */
fun Application.installDsRoutes(runtime: DsRuntime, json: Json, diagnostics: Boolean = true) {
    startCreationWorker(json)
    routing {
        if (diagnostics) registerHealthRoutes(runtime)
        if (diagnostics) get("/openapi.json") { call.respond(OpenApiDocumentResource(json).create()) }
        if (diagnostics) {
            get("/metrics") {
                call.respondText(runtime.metrics.render(runtime.databasePool), ContentType.Text.Plain)
            }
        }
        val koin = getKoin()
        registerDesignSystemFeature(runtime, json, koin)
        registerThemesFeature(runtime, json, koin)
        registerTokensFeature(runtime, json, koin)
        registerComponentsFeature(runtime, json, koin)
    }
}

@Suppress("LongMethod")
private fun Route.registerComponentsFeature(runtime: DsRuntime, json: Json, koin: Koin) {
    coreSettingsRoutes(
        runtime.evaluator,
        koin.get<com.dsbuilder.ds.components.application.ListCoreReleasesUseCase>(),
        koin.get<com.dsbuilder.ds.components.application.SelectCoreReleaseUseCase>(),
        koin.get<com.dsbuilder.ds.components.application.ReadCoreSettingsUseCase>(),
        json,
    )
    coreCompatibilityRoutes(runtime.evaluator, koin.get<GetCoreCompatibilityUseCase>())
    corePreviewRoutes(runtime.evaluator, koin.get<GetCorePreviewUseCase>())
    coreProblemRepairRoutes(runtime.evaluator, koin.get<RepairCoreProblemUseCase>(), json)
    apiMetaImportRoutes(runtime.evaluator, koin.get<ImportApiMetaUseCase>(), json)
    pluginBuildPublishRoutes(
        runtime.evaluator,
        koin.get<PublishPluginBuildUseCase>(),
        koin.get<DsServiceConfiguration>().composePreviewPlugin.limits.maxCompressedBytes,
    )
    activePluginBuildRoutes(runtime.evaluator, koin.get<GetActivePluginBuildUseCase>())
    iconCatalogPublishRoutes(runtime.evaluator, koin.get<PublishIconCatalogUseCase>())
    iconCatalogReadRoutes(runtime.evaluator, koin.get<GetIconCatalogUseCase>())
    componentConfigRoutes(
        runtime.evaluator,
        koin.get<GetComponentConfigUseCase>(),
        koin.get<ImportComponentConfigUseCase>(),
        koin.get<ExportComponentConfigUseCase>(),
        koin.get<GetComponentWebAdapterUseCase>(),
        json,
    )
    coreComponentCatalogRoutes(runtime.evaluator, koin.get<ListComponentsUseCase>())
    coreComponentReadRoutes(runtime.evaluator, koin.get<GetComponentUseCase>())
    corePropertyReadRoutes(runtime.evaluator, koin.get<ListPropertiesUseCase>())
    corePlatformParamReadRoutes(runtime.evaluator, koin.get<ListPropertyPlatformParamsUseCase>())
    coreDependencyReadRoutes(runtime.evaluator, koin.get<ListComponentDependenciesUseCase>())
    coreStateReadRoutes(runtime.evaluator, koin.get<ListStatesUseCase>())
    componentRoutes(
        runtime.evaluator,
        koin.get<ListComponentsUseCase>(),
        koin.get<GetComponentUseCase>(),
        koin.get<CreateComponentUseCase>(),
        koin.get<UpdateComponentUseCase>(),
        koin.get<ListComponentVariationsUseCase>(),
        koin.get<ListComponentPropertiesUseCase>(),
        koin.get<ListDependenciesByComponentUseCase>(),
        koin.get<GetComponentPropertiesWithPlatformParamsUseCase>(),
        koin.get<GetComponentDependenciesWithReuseConfigUseCase>(),
        json,
    )
    designSystemComponentRoutes(
        runtime.evaluator,
        koin.get<ListComponentLinksUseCase>(),
        koin.get<GetDesignSystemComponentUseCase>(),
        koin.get<CreateDesignSystemComponentUseCase>(),
        koin.get<DeleteDesignSystemComponentUseCase>(),
        json,
    )
    componentTemplateRoutes(
        runtime.evaluator,
        koin.get<ListComponentTemplatesUseCase>(),
    )
    componentDependencyRoutes(
        runtime.evaluator,
        koin.get<ListComponentDependenciesUseCase>(),
        koin.get<GetComponentDependencyUseCase>(),
        koin.get<CreateComponentDependencyUseCase>(),
        koin.get<UpdateComponentDependencyUseCase>(),
        json,
    )
    componentReuseConfigRoutes(
        runtime.evaluator,
        koin.get<ListComponentReuseConfigsUseCase>(),
        koin.get<GetComponentReuseConfigUseCase>(),
        koin.get<ListComponentReuseConfigsByDependencyUseCase>(),
        koin.get<CreateComponentReuseConfigUseCase>(),
        koin.get<UpdateComponentReuseConfigUseCase>(),
        koin.get<DeleteComponentReuseConfigUseCase>(),
        json,
    )
    variationRoutes(
        runtime.evaluator,
        koin.get<ListVariationsUseCase>(),
        koin.get<GetVariationUseCase>(),
        koin.get<CreateVariationUseCase>(),
        koin.get<UpdateVariationUseCase>(),
        koin.get<ListVariationStylesUseCase>(),
        koin.get<ListVariationPropertiesUseCase>(),
        json,
    )
    propertyRoutes(
        runtime.evaluator,
        koin.get<ListPropertiesUseCase>(),
        koin.get<GetPropertyUseCase>(),
        koin.get<CreatePropertyUseCase>(),
        koin.get<UpdatePropertyUseCase>(),
        json,
    )
    propertyPlatformParamRoutes(
        runtime.evaluator,
        koin.get<ListPropertyPlatformParamsUseCase>(),
        koin.get<GetPropertyPlatformParamUseCase>(),
        koin.get<CreatePropertyPlatformParamUseCase>(),
        koin.get<UpdatePropertyPlatformParamUseCase>(),
        json,
    )
    propertyVariationRoutes(
        runtime.evaluator,
        koin.get<ListPropertyVariationsUseCase>(),
        koin.get<GetPropertyVariationUseCase>(),
        koin.get<CreatePropertyVariationUseCase>(),
        json,
    )
    variationPlatformParamAdjustmentRoutes(
        runtime.evaluator,
        koin.get<ListVariationPlatformParamAdjustmentsUseCase>(),
        koin.get<GetVariationPlatformParamAdjustmentUseCase>(),
        koin.get<CreateVariationPlatformParamAdjustmentUseCase>(),
        koin.get<UpdateVariationPlatformParamAdjustmentUseCase>(),
        koin.get<DeleteVariationPlatformParamAdjustmentUseCase>(),
        json,
    )
    invariantPlatformParamAdjustmentRoutes(
        runtime.evaluator,
        koin.get<ListInvariantPlatformParamAdjustmentsUseCase>(),
        koin.get<GetInvariantPlatformParamAdjustmentUseCase>(),
        koin.get<CreateInvariantPlatformParamAdjustmentUseCase>(),
        koin.get<UpdateInvariantPlatformParamAdjustmentUseCase>(),
        koin.get<DeleteInvariantPlatformParamAdjustmentUseCase>(),
        json,
    )
    styleRoutes(
        runtime.evaluator,
        koin.get<ListStylesUseCase>(),
        koin.get<GetStyleUseCase>(),
        koin.get<ListStylesByVariationAndDesignSystemUseCase>(),
        koin.get<CreateStyleUseCase>(),
        koin.get<UpdateStyleUseCase>(),
        koin.get<DeleteStyleUseCase>(),
        json,
    )
    appearanceRoutes(
        runtime.evaluator,
        koin.get<ListAppearancesUseCase>(),
        koin.get<ListComponentConfigurationsUseCase>(),
        koin.get<GetAppearanceUseCase>(),
        koin.get<CreateAppearanceUseCase>(),
        koin.get<UpdateAppearanceUseCase>(),
        koin.get<DeleteAppearanceUseCase>(),
        koin.get<ListAppearanceVariationAxesUseCase>(),
        json,
    )
    appearanceEditorRoutes(
        runtime.evaluator,
        koin.get<GetAppearanceEditorModelUseCase>(),
        koin.get<GetResolvedComponentPropertiesUseCase>(),
        koin.get<GetComponentTokenReferencesUseCase>(),
        koin.get<AddAppearanceAxisUseCase>(),
        koin.get<RemoveAppearanceAxisUseCase>(),
        koin.get<ReorderAppearanceAxesUseCase>(),
        koin.get<AddAppearanceAxisValueUseCase>(),
        koin.get<RemoveAppearanceAxisValueUseCase>(),
        koin.get<ReorderAppearanceAxisValuesUseCase>(),
        koin.get<SetAppearancePropertyValueUseCase>(),
        koin.get<RemoveAppearancePropertyValueUseCase>(),
        koin.get<ReorderAppearanceStatesUseCase>(),
        koin.get<CreateAppearanceConfigurationUseCase>(),
        koin.get<DuplicateAppearanceConfigurationUseCase>(),
        json,
    )
    componentEditorBundleRoutes(runtime.evaluator, koin.get<GetComponentEditorBundleUseCase>())
    appearanceVariationRoutes(
        runtime.evaluator,
        koin.get<ListAppearanceVariationsUseCase>(),
        koin.get<GetAppearanceVariationUseCase>(),
        koin.get<CreateAppearanceVariationUseCase>(),
        koin.get<UpdateAppearanceVariationUseCase>(),
        koin.get<DeleteAppearanceVariationUseCase>(),
        json,
    )
    appearanceVariationValueRoutes(
        runtime.evaluator,
        koin.get<ListAppearanceVariationValuesUseCase>(),
        koin.get<GetAppearanceVariationValueUseCase>(),
        koin.get<CreateAppearanceVariationValueUseCase>(),
        koin.get<UpdateAppearanceVariationValueUseCase>(),
        koin.get<DeleteAppearanceVariationValueUseCase>(),
        json,
    )
    variationPropertyValueRoutes(
        runtime.evaluator,
        koin.get<ListVariationPropertyValuesUseCase>(),
        koin.get<GetVariationPropertyValueUseCase>(),
        koin.get<ListVariationPropertyValuesByStyleUseCase>(),
        koin.get<ListVariationPropertyValuesByAppearanceUseCase>(),
        koin.get<CreateVariationPropertyValueUseCase>(),
        koin.get<UpdateVariationPropertyValueUseCase>(),
        koin.get<DeleteVariationPropertyValueUseCase>(),
        json,
    )
    invariantPropertyValueRoutes(
        runtime.evaluator,
        koin.get<ListInvariantPropertyValuesUseCase>(),
        koin.get<GetInvariantPropertyValueUseCase>(),
        koin.get<ListInvariantPropertyValuesByComponentAndDesignSystemUseCase>(),
        koin.get<CreateInvariantPropertyValueUseCase>(),
        koin.get<UpdateInvariantPropertyValueUseCase>(),
        koin.get<DeleteInvariantPropertyValueUseCase>(),
        json,
    )
    stateRoutes(
        runtime.evaluator,
        koin.get<ListStatesUseCase>(),
        koin.get<GetStateUseCase>(),
        koin.get<GetStateImpactUseCase>(),
        koin.get<CreateStateUseCase>(),
        koin.get<UpdateStateUseCase>(),
        json,
    )
    stateSetRoutes(
        runtime.evaluator,
        koin.get<ListStateSetsUseCase>(),
        koin.get<GetStateSetUseCase>(),
        koin.get<ResolveStateSetUseCase>(),
        json,
    )
    styleCombinationRoutes(
        runtime.evaluator,
        koin.get<ListStyleCombinationsUseCase>(),
        koin.get<GetStyleCombinationUseCase>(),
        koin.get<CreateStyleCombinationUseCase>(),
        koin.get<UpdateStyleCombinationUseCase>(),
        koin.get<DeleteStyleCombinationUseCase>(),
        koin.get<ListMembersByStyleCombinationUseCase>(),
        koin.get<AddStyleCombinationMemberUseCase>(),
        json,
    )
    styleCombinationMemberRoutes(
        runtime.evaluator,
        koin.get<ListStyleCombinationMembersUseCase>(),
        koin.get<GetStyleCombinationMemberUseCase>(),
        koin.get<CreateStyleCombinationMemberUseCase>(),
        koin.get<DeleteStyleCombinationMemberUseCase>(),
        json,
    )
}

private fun Route.registerHealthRoutes(runtime: DsRuntime) {
    get("/health") { call.respond(HealthResponse("ok")) }
    get("/ready") {
        val databaseReady = runCatching {
            transaction(db = runtime.database) { exec("SELECT 1") }
        }.isSuccess
        val response = ReadinessResponse(
            status = if (databaseReady) "ready" else "not-ready",
            database = databaseReady,
            flyway = runtime.flywayValidated,
            applicationRegistered = runtime.policyCoverageValid,
            policyVersion = runtime.accessPolicy.diagnostics.policyVersion,
            policySha256 = runtime.accessPolicy.diagnostics.contentSha256,
        )
        val ready = databaseReady && runtime.flywayValidated && runtime.policyCoverageValid
        call.respond(if (ready) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable, response)
    }
}

private fun Route.registerDesignSystemFeature(runtime: DsRuntime, json: Json, koin: Koin) {
    designDocumentRoutes(runtime.evaluator, koin.get(), koin.get(), koin.get(), json)
    themeImportRoutes(runtime.evaluator, koin.get(), json)
    designSystemTransferRoutes(runtime.evaluator, koin.get(), koin.get(), json)
    designSystemRoutes(
        runtime.evaluator,
        koin.get<ListDesignSystemsUseCase>(),
        koin.get<GetDesignSystemUseCase>(),
        koin.get<CreateDesignSystemUseCase>(),
        koin.get<com.dsbuilder.ds.designsystems.application.StartCreationUseCase>(),
        koin.get<com.dsbuilder.ds.designsystems.application.GetCreationStatusUseCase>(),
        koin.get<com.dsbuilder.ds.designsystems.application.ListComposeSeedOptionsUseCase>(),
        koin.get<UpdateDesignSystemUseCase>(),
        koin.get<DeleteDesignSystemUseCase>(),
        koin.get<ListDesignSystemComponentsUseCase>(),
        koin.get<ListDesignSystemTokensUseCase>(),
        koin.get<ListDesignSystemComponentStylesUseCase>(),
        json,
    )
    designSystemVersionRoutes(
        runtime.evaluator,
        koin.get<GetDesignSystemVersionUseCase>(),
        koin.get<ListVersionsByDesignSystemUseCase>(),
        koin.get<CreateDesignSystemVersionUseCase>(),
        json,
    )
    designSystemChangeRoutes(
        runtime.evaluator,
        koin.get<ListDraftChangesUseCase>(),
        koin.get<RevertDraftChangeUseCase>(),
        koin.get<RevertDraftChangesUseCase>(),
        json,
    )
    draftInvalidationRoutes(
        runtime.evaluator,
        koin.get<GetDesignSystemDraftCursorUseCase>(),
        koin.get<DraftInvalidationStream>(),
        json,
    )
}

private fun Route.registerThemesFeature(runtime: DsRuntime, json: Json, koin: Koin) {
    tenantRoutes(
        runtime.evaluator,
        koin.get<ListTenantsUseCase>(),
        koin.get<GetTenantUseCase>(),
        koin.get<CreateTenantUseCase>(),
        koin.get<DuplicateTenantUseCase>(),
        koin.get<UpdateTenantUseCase>(),
        koin.get<DeleteTenantUseCase>(),
        koin.get<GetTenantTokenValuesUseCase>(),
        koin.get<SaveTenantTokenValuesUseCase>(),
        json,
    )
    tenantPaletteRoutes(runtime.evaluator, koin.get<TenantPaletteUseCases>())
    colorTokenUsagesRoute(runtime.evaluator, koin.get<GetColorTokenUsagesUseCase>())
    colorTokenRoutes(runtime.evaluator, koin.get<ColorTokenUseCases>())
    tokenGroupRoutes(runtime.evaluator, koin.get<TokenGroupUseCases>())
    sizeTokenRoutes(runtime.evaluator, koin.get<SizeTokenUseCases>())
    typographyStyleRoutes(runtime.evaluator, koin.get<TypographyStyleUseCases>())
}

private fun Route.registerTokensFeature(runtime: DsRuntime, json: Json, koin: Koin) {
    tokenRoutes(
        runtime.evaluator,
        koin.get<GetTokenUseCase>(),
        koin.get<CreateTokenUseCase>(),
        koin.get<UpdateTokenUseCase>(),
        koin.get<DeleteTokenUseCase>(),
        koin.get<GetTokenValuesUseCase>(),
        json,
    )
    tokenValueRoutes(
        runtime.evaluator,
        koin.get<ListTokenValuesUseCase>(),
        koin.get<GetTokenValueUseCase>(),
        koin.get<CreateTokenValueUseCase>(),
        koin.get<UpdateTokenValueUseCase>(),
        koin.get<DeleteTokenValueUseCase>(),
        json,
    )
    paletteRoutes(
        runtime.evaluator,
        koin.get<ListPaletteUseCase>(),
        koin.get<GetPaletteEntryUseCase>(),
        koin.get<ListPaletteByTypeUseCase>(),
        koin.get<CreatePaletteEntryUseCase>(),
        koin.get<UpdatePaletteEntryUseCase>(),
        koin.get<DeletePaletteEntryUseCase>(),
        json,
    )
}

/** Создаёт ресурсы, принадлежащие подсистеме DS. */
// При ошибке инициализации закрываем пул и повторно выбрасываем исходную ошибку.
@Suppress("TooGenericExceptionCaught")
fun createDsRuntime(configuration: DsServiceConfiguration, sharedEvaluator: PolicyEvaluator? = null): DsRuntime {
    val evaluator = sharedEvaluator
        ?: PolicyEvaluator(AuthorizationPolicyLoader.load(configuration.authorizationPolicyPath))
    val manifestPermissions = OpenApiDocumentResource(Json.Default).permissions()
    val missingPermissions = manifestPermissions - evaluator.policy.permissions.toSet()
    check(missingPermissions.isEmpty()) {
        "Authorization policy does not define manifest permissions: ${missingPermissions.sorted().joinToString()}"
    }
    val databasePool = PostgresDatabasePool.create(
        configuration.databaseUrl,
        configuration.databaseUser,
        configuration.databasePassword,
        configuration.databasePoolSize,
        configuration.databaseConnectionTimeoutMs,
    )
    try {
        val (migration, flywayValidated) = migrateDsSchema(configuration)
        val draftInvalidations = PostgresDraftInvalidationStream.create(
            configuration.databaseUrl,
            configuration.databaseUser,
            configuration.databasePassword,
        )
        return DsRuntime(
            databasePool,
            evaluator,
            DsAccessPolicy(evaluator),
            DsMetrics(),
            migration,
            flywayValidated,
            policyCoverageValid = true,
            draftInvalidations = draftInvalidations,
            draftInvalidationResource = draftInvalidations,
        )
    } catch (failure: Throwable) {
        databasePool.close()
        throw failure
    }
}

private fun migrateDsSchema(
    configuration: DsServiceConfiguration,
): Pair<org.flywaydb.core.api.output.MigrateResult?, Boolean> {
    val flyway = Flyway.configure()
        .dataSource(configuration.databaseUrl, configuration.databaseUser, configuration.databasePassword)
        .locations("classpath:dsbuilder/ds/db/migration")
        .validateMigrationNaming(true)
        .load()
    if (configuration.adoptExistingSchema) {
        val expectedFingerprint = requireNotNull(configuration.expectedSchemaFingerprint) {
            "DS_EXPECTED_SCHEMA_SHA256 is required when adoption is enabled"
        }
        DriverManager.getConnection(
            configuration.databaseUrl,
            configuration.databaseUser,
            configuration.databasePassword,
        ).use { connection ->
            ExistingDatabaseAdopter(SchemaFingerprintCalculator()).adopt(connection, flyway, expectedFingerprint)
        }
    }
    val migration = if (configuration.runFlyway) {
        flyway.migrate()
    } else {
        null
    }
    val flywayValidated = configuration.runFlyway && flyway.validateWithResult().validationSuccessful
    check(!configuration.runFlyway || flywayValidated) { "Flyway validation failed" }
    return migration to flywayValidated
}

private fun String.jsonLogValue(): String =
    replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").take(512)

@Serializable
private data class HealthResponse(val status: String)

@Serializable
private data class ReadinessResponse(
    val status: String,
    val database: Boolean,
    val flyway: Boolean,
    val applicationRegistered: Boolean,
    val policyVersion: String,
    val policySha256: String,
)
