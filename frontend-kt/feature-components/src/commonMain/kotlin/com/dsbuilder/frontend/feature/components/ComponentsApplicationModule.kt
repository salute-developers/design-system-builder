package com.dsbuilder.frontend.feature.components

import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.ProjectContextReader
import com.dsbuilder.frontend.core.application.RuntimeRequestResolver
import com.dsbuilder.frontend.core.domain.TargetPlatform
import com.dsbuilder.frontend.core.network.ApiUrlResolver
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.platform.PlatformCapabilityRunner
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.dsbuilder.frontend.feature.components.application.ApiMetaRemoteSource
import com.dsbuilder.frontend.feature.components.application.ApiMetaSource
import com.dsbuilder.frontend.feature.components.application.ComponentConfigRemoteSource
import com.dsbuilder.frontend.feature.components.application.ComponentPackageDirectoryReader
import com.dsbuilder.frontend.feature.components.application.ComponentPackageLoader
import com.dsbuilder.frontend.feature.components.application.ComponentReadRemoteSource
import com.dsbuilder.frontend.feature.components.application.ComponentReadUseCases
import com.dsbuilder.frontend.feature.components.application.EditComponentUseCase
import com.dsbuilder.frontend.feature.components.application.FetchComponentsUseCase
import com.dsbuilder.frontend.feature.components.application.GenerateComponentsUseCase
import com.dsbuilder.frontend.feature.components.application.IconCatalogRemoteSource
import com.dsbuilder.frontend.feature.components.application.IconManifestStore
import com.dsbuilder.frontend.feature.components.application.ImportApiMetaUseCase
import com.dsbuilder.frontend.feature.components.application.LocalComponentPackageWriter
import com.dsbuilder.frontend.feature.components.application.PreviewPluginArchiveSource
import com.dsbuilder.frontend.feature.components.application.PreviewPluginRemoteSource
import com.dsbuilder.frontend.feature.components.application.PublishIconCatalogUseCase
import com.dsbuilder.frontend.feature.components.application.PublishPreviewPluginUseCase
import com.dsbuilder.frontend.feature.components.application.PushComponentsUseCase
import com.dsbuilder.frontend.feature.components.application.SearchIconsUseCase
import com.dsbuilder.frontend.feature.components.application.WebAdapterFileSource
import com.dsbuilder.frontend.feature.components.application.WebAdapterFileWriter
import com.dsbuilder.frontend.feature.components.data.DefaultComponentPackageLoader
import com.dsbuilder.frontend.feature.components.data.FileIconManifestStore
import com.dsbuilder.frontend.feature.components.data.HttpApiMetaRemoteSource
import com.dsbuilder.frontend.feature.components.data.HttpComponentConfigRemoteSource
import com.dsbuilder.frontend.feature.components.data.HttpComponentEditRemoteSource
import com.dsbuilder.frontend.feature.components.data.HttpComponentReadRemoteSource
import com.dsbuilder.frontend.feature.components.data.HttpIconCatalogReader
import com.dsbuilder.frontend.feature.components.data.HttpIconCatalogRemoteSource
import com.dsbuilder.frontend.feature.components.data.HttpPreviewPluginRemoteSource
import com.dsbuilder.frontend.feature.components.data.HttpWebAdapterFileSource
import com.dsbuilder.frontend.feature.components.data.LocalApiMetaFileSource
import com.dsbuilder.frontend.feature.components.data.LocalComponentPackageDirectoryReader
import com.dsbuilder.frontend.feature.components.data.LocalComponentPackageFileWriter
import com.dsbuilder.frontend.feature.components.data.LocalPreviewPluginArchiveSource
import com.dsbuilder.frontend.feature.components.data.LocalWebAdapterFileWriter
import com.dsbuilder.frontend.feature.components.data.encodePreviewCoreImportRequest
import com.dsbuilder.frontend.feature.components.domain.ComponentPackageWritePlanBuilder
import com.dsbuilder.frontend.feature.components.domain.apimeta.ComposeApiMetaNormalizer
import com.dsbuilder.frontend.feature.components.domain.apimeta.SwiftUiApiMetaNormalizer
import com.dsbuilder.frontend.feature.components.domain.apimeta.ViewApiMetaNormalizer
import com.dsbuilder.frontend.feature.components.domain.apimeta.WebApiMetaNormalizer
import com.dsbuilder.frontend.feature.components.domain.codec.ConfigCodec
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Создает Koin module для прикладного слоя фичи `components`.
 */
public fun componentsApplicationModule(): Module = module {
    single { EditComponentUseCase(RuntimeRequestResolver(get(), get(), get()), HttpComponentEditRemoteSource(get())) }
    single { ConfigCodec() }
    single<ComponentPackageLoader> {
        DefaultComponentPackageLoader(fileSystem = get<WorkspaceFileSystem>())
    }
    single<ComponentConfigRemoteSource> {
        HttpComponentConfigRemoteSource(httpClientFactory = get<AuthenticatedHttpClientFactory>())
    }
    single<ComponentReadRemoteSource> { HttpComponentReadRemoteSource(get(), get()) }
    single { ComponentReadUseCases(RuntimeRequestResolver(get(), get(), get()), get()) }
    single { SearchIconsUseCase(get(), get(), HttpIconCatalogReader(get())) }
    single {
        PushComponentsUseCase(
            projectContextReader = get<ProjectContextReader>(),
            credentialProvider = get<CredentialProvider>(),
            apiUrlResolver = get<ApiUrlResolver>(),
            componentPackageLoader = get<ComponentPackageLoader>(),
            remoteSource = get<ComponentConfigRemoteSource>(),
            codec = get<ConfigCodec>(),
        )
    }
    single<ComponentPackageDirectoryReader> {
        LocalComponentPackageDirectoryReader(fileSystem = get<WorkspaceFileSystem>())
    }
    single<LocalComponentPackageWriter> {
        LocalComponentPackageFileWriter(fileSystem = get<WorkspaceFileSystem>())
    }
    single<WebAdapterFileSource> { HttpWebAdapterFileSource(get<AuthenticatedHttpClientFactory>()) }
    single<WebAdapterFileWriter> { LocalWebAdapterFileWriter(get<WorkspaceFileSystem>()) }
    single { ComponentPackageWritePlanBuilder() }
    single {
        FetchComponentsUseCase(
            projectContextReader = get<ProjectContextReader>(),
            credentialProvider = get<CredentialProvider>(),
            apiUrlResolver = get<ApiUrlResolver>(),
            remoteSource = get<ComponentConfigRemoteSource>(),
            directoryReader = get<ComponentPackageDirectoryReader>(),
            writer = get<LocalComponentPackageWriter>(),
            codec = get<ConfigCodec>(),
            planBuilder = get<ComponentPackageWritePlanBuilder>(),
            webAdapterSource = get<WebAdapterFileSource>(),
            webAdapterWriter = get<WebAdapterFileWriter>(),
        )
    }
    single { GenerateComponentsUseCase(get<PlatformCapabilityRunner>()) }
    apiMetaBindings()
}

/**
 * Связывает импорт API-меты: источник меты, HTTP-адаптер и use case команды `components import-api`.
 */
private fun Module.apiMetaBindings() {
    single { ComposeApiMetaNormalizer() }
    single { ViewApiMetaNormalizer() }
    single { SwiftUiApiMetaNormalizer() }
    single { WebApiMetaNormalizer() }
    single<ApiMetaSource> { LocalApiMetaFileSource(fileSystem = get<WorkspaceFileSystem>()) }
    single<ApiMetaRemoteSource> { HttpApiMetaRemoteSource(get<AuthenticatedHttpClientFactory>()) }
    single {
        ImportApiMetaUseCase(
            credentialProvider = get<CredentialProvider>(),
            apiUrlResolver = get<ApiUrlResolver>(),
            metaSource = get<ApiMetaSource>(),
            remoteSource = get<ApiMetaRemoteSource>(),
            normalizers = mapOf(
                TargetPlatform.COMPOSE to get<ComposeApiMetaNormalizer>(),
                TargetPlatform.ANDROID_VIEW to get<ViewApiMetaNormalizer>(),
                TargetPlatform.SWIFT_UI to get<SwiftUiApiMetaNormalizer>(),
                TargetPlatform.REACT to get<WebApiMetaNormalizer>(),
            ),
        )
    }
    single<PreviewPluginArchiveSource> { LocalPreviewPluginArchiveSource(get<WorkspaceFileSystem>()) }
    single<PreviewPluginRemoteSource> { HttpPreviewPluginRemoteSource(get<AuthenticatedHttpClientFactory>()) }
    single {
        PublishPreviewPluginUseCase(
            credentialProvider = get<CredentialProvider>(),
            apiUrlResolver = get<ApiUrlResolver>(),
            archiveSource = get<PreviewPluginArchiveSource>(),
            remoteSource = get<PreviewPluginRemoteSource>(),
            encodeCoreImportRequest = ::encodePreviewCoreImportRequest,
            normalizers = mapOf(
                TargetPlatform.COMPOSE to get<ComposeApiMetaNormalizer>(),
                TargetPlatform.REACT to get<WebApiMetaNormalizer>(),
            ),
        )
    }
    single<IconManifestStore> { FileIconManifestStore(get<WorkspaceFileSystem>()) }
    single<IconCatalogRemoteSource> { HttpIconCatalogRemoteSource(get<AuthenticatedHttpClientFactory>()) }
    single {
        PublishIconCatalogUseCase(
            credentialProvider = get<CredentialProvider>(),
            apiUrlResolver = get<ApiUrlResolver>(),
            manifestStore = get<IconManifestStore>(),
            remoteSource = get<IconCatalogRemoteSource>(),
        )
    }
}
