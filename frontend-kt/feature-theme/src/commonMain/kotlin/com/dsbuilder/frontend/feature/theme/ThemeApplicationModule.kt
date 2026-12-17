package com.dsbuilder.frontend.feature.theme

import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.ProjectApiUrlProvider
import com.dsbuilder.frontend.core.application.ProjectContextReader
import com.dsbuilder.frontend.core.application.RuntimeRequestResolver
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.platform.PlatformCapabilityRunner
import com.dsbuilder.frontend.core.workspace.ProjectConfigStore
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.dsbuilder.frontend.feature.theme.application.EditThemeUseCase
import com.dsbuilder.frontend.feature.theme.application.EditTokenUseCase
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteUseCase
import com.dsbuilder.frontend.feature.theme.application.FetchThemesUseCase
import com.dsbuilder.frontend.feature.theme.application.GeneratePaletteUseCase
import com.dsbuilder.frontend.feature.theme.application.GenerateThemeUseCase
import com.dsbuilder.frontend.feature.theme.application.ListThemeAliasesUseCase
import com.dsbuilder.frontend.feature.theme.application.LocalThemeWriter
import com.dsbuilder.frontend.feature.theme.application.ReadTokenEditDataUseCase
import com.dsbuilder.frontend.feature.theme.application.RemoteThemeDataSource
import com.dsbuilder.frontend.feature.theme.application.SetThemeAliasUseCase
import com.dsbuilder.frontend.feature.theme.application.ThemeAliasConfigRepository
import com.dsbuilder.frontend.feature.theme.application.UnsetThemeAliasUseCase
import com.dsbuilder.frontend.feature.theme.data.HttpRemoteThemeDataSource
import com.dsbuilder.frontend.feature.theme.data.HttpThemeEditRemoteSource
import com.dsbuilder.frontend.feature.theme.data.HttpTokenEditDataSource
import com.dsbuilder.frontend.feature.theme.data.HttpTokenEditRemoteSource
import com.dsbuilder.frontend.feature.theme.data.LocalPaletteConfigFileReader
import com.dsbuilder.frontend.feature.theme.data.LocalPaletteFileWriter
import com.dsbuilder.frontend.feature.theme.data.LocalThemeAliasConfigRepository
import com.dsbuilder.frontend.feature.theme.data.LocalThemeFileWriter
import com.dsbuilder.frontend.feature.theme.domain.ThemeWritePlanBuilder
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Создает Koin module для прикладного слоя фичи `theme`.
 */
public fun themeApplicationModule(): Module = module {
    single { EditThemeUseCase(RuntimeRequestResolver(get(), get(), get()), HttpThemeEditRemoteSource(get())) }
    single { EditTokenUseCase(RuntimeRequestResolver(get(), get(), get()), HttpTokenEditRemoteSource(get())) }
    single { ReadTokenEditDataUseCase(RuntimeRequestResolver(get(), get(), get()), HttpTokenEditDataSource(get())) }
    single { HttpRemoteThemeDataSource(get<AuthenticatedHttpClientFactory>()) }
    single<RemoteThemeDataSource> { get<HttpRemoteThemeDataSource>() }
    single { ThemeWritePlanBuilder() }
    single<LocalThemeWriter> {
        LocalThemeFileWriter(
            fileSystem = get<WorkspaceFileSystem>(),
            projectConfigStore = get<ProjectConfigStore>(),
        )
    }
    single<ThemeAliasConfigRepository> { LocalThemeAliasConfigRepository(get<ProjectConfigStore>()) }
    single { ListThemeAliasesUseCase(get<ThemeAliasConfigRepository>()) }
    single { SetThemeAliasUseCase(get<ThemeAliasConfigRepository>()) }
    single { UnsetThemeAliasUseCase(get<ThemeAliasConfigRepository>()) }
    single {
        FetchThemesUseCase(
            projectContextReader = get<ProjectContextReader>(),
            credentialProvider = get<CredentialProvider>(),
            projectApiUrlProvider = get<ProjectApiUrlProvider>(),
            remoteThemeDataSource = get<RemoteThemeDataSource>(),
            writePlanBuilder = get<ThemeWritePlanBuilder>(),
            localThemeWriter = get<LocalThemeWriter>(),
        )
    }
    single { GenerateThemeUseCase(get<PlatformCapabilityRunner>()) }
    single {
        FetchPaletteUseCase(
            projectContextReader = get<ProjectContextReader>(),
            credentialProvider = get<CredentialProvider>(),
            projectApiUrlProvider = get<ProjectApiUrlProvider>(),
            remotePaletteSource = get<HttpRemoteThemeDataSource>(),
            localPaletteConfigReader = LocalPaletteConfigFileReader(
                get<WorkspaceFileSystem>(),
                get<ProjectConfigStore>(),
            ),
            localPaletteWriter = LocalPaletteFileWriter(get<WorkspaceFileSystem>(), get<ProjectConfigStore>()),
        )
    }
    single { GeneratePaletteUseCase(get<PlatformCapabilityRunner>()) }
}
