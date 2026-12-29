package com.dsbuilder.ds.designsystems.di

import com.dsbuilder.ds.core.application.DraftChangeHandler
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentCreateExecutor
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemVersionUseCase
import com.dsbuilder.ds.designsystems.application.DeleteDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.DesignSystemAccess
import com.dsbuilder.ds.designsystems.application.DesignSystemAggregateRepository
import com.dsbuilder.ds.designsystems.application.DesignSystemCatalogCounts
import com.dsbuilder.ds.designsystems.application.DesignSystemPublicationSync
import com.dsbuilder.ds.designsystems.application.DesignSystemRepository
import com.dsbuilder.ds.designsystems.application.DesignSystemVersionRepository
import com.dsbuilder.ds.designsystems.application.DraftChangeRepository
import com.dsbuilder.ds.designsystems.application.GetDesignSystemDraftCursorUseCase
import com.dsbuilder.ds.designsystems.application.GetDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.GetDesignSystemVersionUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemAppearancesUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentStylesUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentsUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemTenantsUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemTokensUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemVersionsUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemsUseCase
import com.dsbuilder.ds.designsystems.application.ListDraftChangesUseCase
import com.dsbuilder.ds.designsystems.application.ListVersionsByDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.RevertDraftChangeUseCase
import com.dsbuilder.ds.designsystems.application.RevertDraftChangesUseCase
import com.dsbuilder.ds.designsystems.application.UpdateDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.VersionBoundaryRepository
import com.dsbuilder.ds.designsystems.data.ExposedDesignSystemAggregateRepository
import com.dsbuilder.ds.designsystems.data.ExposedDesignSystemCatalogCounts
import com.dsbuilder.ds.designsystems.data.ExposedDesignSystemRepository
import com.dsbuilder.ds.designsystems.data.ExposedDesignSystemVersionRepository
import com.dsbuilder.ds.designsystems.data.ExposedDraftChangeRepository
import com.dsbuilder.ds.designsystems.data.ExposedVersionBoundaryRepository
import com.dsbuilder.ds.designsystems.data.HttpDesignSystemPublicationSync
import com.dsbuilder.ds.designsystems.data.designSystemDraftChangeHandler
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose
import java.net.URI
import java.util.UUID

/** Dependency bindings owned by the design-systems feature. */
val designSystemsModule = module {
    single<com.dsbuilder.ds.designsystems.application.DesignDocumentRepository> {
        com.dsbuilder.ds.designsystems.data.ExposedDesignDocumentRepository()
    }
    single<DraftChangeHandler>(named("design-document")) {
        com.dsbuilder.ds.designsystems.data.designDocumentDraftChangeHandler()
    }
    factory { com.dsbuilder.ds.designsystems.application.ReadDesignDocumentUseCase(get(), get(), get()) }
    factory { com.dsbuilder.ds.designsystems.application.CreateDesignDocumentUseCase(get(), get(), get(), get()) }
    factory { com.dsbuilder.ds.designsystems.application.SaveDesignDocumentUseCase(get(), get(), get()) }
    single<DesignSystemCatalogCounts> {
        ExposedDesignSystemCatalogCounts(get())
    }
    single<DraftChangeHandler>(named("design-system")) { designSystemDraftChangeHandler() }
    single<com.dsbuilder.ds.designsystems.application.CreationQueue> {
        com.dsbuilder.ds.designsystems.data.PostgresCreationQueue(get(named("webSeedCoreChannel")))
    }
    factory {
        com.dsbuilder.ds.designsystems.application.ProcessCreationUseCase(
            get(),
            get(),
            get(),
            get(),
            get(),
            get(),
        )
    }
    factory {
        com.dsbuilder.ds.designsystems.application.StartCreationUseCase(
            get(),
            get(),
            get(),
            get(named("composeSeedCoreChannel")),
        )
    }
    factory { com.dsbuilder.ds.designsystems.application.GetCreationStatusUseCase(get(), get(), get()) }
    single<DesignSystemRepository> { ExposedDesignSystemRepository() }
    single<DesignSystemVersionRepository> { ExposedDesignSystemVersionRepository(get(), get()) }
    single<DesignSystemAggregateRepository> { ExposedDesignSystemAggregateRepository() }
    single<VersionBoundaryRepository> { ExposedVersionBoundaryRepository() }
    single<DraftChangeRepository> {
        ExposedDraftChangeRepository(getAll(), getAll(), getAll(), getAll(), getAll(), getAll(), getAll())
    }
    factory {
        com.dsbuilder.ds.designsystems.application.ListComposeSeedOptionsUseCase(
            get(),
            get(),
            get(),
            get<CreateDesignSystemUseCase>()::probeComposeRelease,
        )
    }
    factory { ListDesignSystemsUseCase(get(), get(), get()) }
    factory { GetDesignSystemUseCase(get(), get(), get()) }
    factory<DesignSystemAccess> {
        val reader = get<GetDesignSystemUseCase>()
        DesignSystemAccess { context, id ->
            when (val result = reader.execute(context, DesignSystemId(UUID.fromString(id)))) {
                is DsResult.Failure -> result
                is DsResult.Success -> DsResult.Success(Unit)
            }
        }
    }
    factory { GetDesignSystemDraftCursorUseCase(get(), get(), get()) }
    factory {
        CreateDesignSystemUseCase(
            get(), get(), get(), get(), get(), get(), get(),
            IdempotentCreateExecutor(
                get(),
            ),
            get(), get(), get(),
        )
    }
    factory { UpdateDesignSystemUseCase(get(), get(), get()) }
    factory { DeleteDesignSystemUseCase(get(), get(), get()) }
    factory { ListDesignSystemVersionsUseCase(get(), get(), get()) }
    factory { GetDesignSystemVersionUseCase(get(), get(), get()) }
    factory { ListVersionsByDesignSystemUseCase(get(), get(), get()) }
    factory { CreateDesignSystemVersionUseCase(get(), get(), get(), get(), get()) }
    factory { ListDesignSystemComponentsUseCase(get(), get(), get()) }
    factory { ListDesignSystemTokensUseCase(get(), get(), get()) }
    factory { ListDesignSystemComponentStylesUseCase(get(), get(), get()) }
    factory { ListDesignSystemTenantsUseCase(get(), get(), get()) }
    factory { ListDesignSystemAppearancesUseCase(get(), get(), get()) }
    factory { ListDraftChangesUseCase(get(), get(), get()) }
    factory { RevertDraftChangeUseCase(get(), get(), get(), get()) }
    factory { RevertDraftChangesUseCase(get(), get(), get(), get()) }
}

/** Подключает синхронизацию новой версии, если заданы адрес шлюза и токен. */
fun designSystemPublicationSyncModule(syncGateway: URI?, syncToken: String) = module {
    single<DesignSystemPublicationSync> {
        if (syncGateway == null || syncToken.isBlank()) {
            DesignSystemPublicationSync { _, _ -> }
        } else {
            HttpDesignSystemPublicationSync(syncGateway, syncToken)
        }
    } onClose { (it as? HttpDesignSystemPublicationSync)?.close() }
}
