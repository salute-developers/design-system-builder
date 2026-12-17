package com.dsbuilder.frontend.feature.theme

import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.CredentialResult
import com.dsbuilder.frontend.core.application.ProjectApiUrlProvider
import com.dsbuilder.frontend.core.application.ProjectContextReadResult
import com.dsbuilder.frontend.core.application.ProjectContextReader
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.auth.BackendCredentialType
import com.dsbuilder.frontend.core.domain.CredentialEnvName
import com.dsbuilder.frontend.core.domain.DesignSystemId
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.core.domain.ProjectId
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteCommand
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteResult
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteUseCase
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteConfig
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteConfigReader
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteConfigResult
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteWriteResult
import com.dsbuilder.frontend.feature.theme.application.LocalPaletteWriter
import com.dsbuilder.frontend.feature.theme.application.RemotePaletteSource
import com.dsbuilder.frontend.feature.theme.application.RemoteTenantThemeCommand
import com.dsbuilder.frontend.feature.theme.application.RemoteThemeCommand
import com.dsbuilder.frontend.feature.theme.application.RemoteThemeResult
import com.dsbuilder.frontend.feature.theme.domain.PaletteColorSpace
import com.dsbuilder.frontend.feature.theme.domain.PaletteColors
import com.dsbuilder.frontend.feature.theme.domain.PaletteItem
import com.dsbuilder.frontend.feature.theme.domain.PaletteRamp
import com.dsbuilder.frontend.feature.theme.domain.Tenant
import com.dsbuilder.frontend.feature.theme.domain.TenantPalette
import com.dsbuilder.frontend.feature.theme.domain.TenantPaletteGroup
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FetchPaletteUseCaseTest {
    private val context = ProjectContext(
        projectId = ProjectId("project-a"),
        designSystemId = DesignSystemId("ds-a"),
        credentialEnvName = CredentialEnvName("DSBUILDER_API_KEY"),
        configPath = "/work/.sdds/config.json",
    )

    @Test
    fun externalBoundaryReachesEveryTenantRead() = runTest {
        val source = FakeSource(responseReadContext = "fresh-boundary")

        val result = useCase(source, LocalPaletteConfig(tenant = "Main")).execute(
            command(readContext = "pinned-boundary"),
        )

        assertIs<FetchPaletteResult.Fetched>(result)
        assertEquals(listOf("tenants:pinned-boundary", "tenant-palette:tenant-a:pinned-boundary"), source.calls)
        assertEquals("pinned-boundary", result.readContext)
    }

    @Test
    fun tenantPaletteUsesBoundaryOfTenantsResponseWithoutExternalOne() = runTest {
        val source = FakeSource(responseReadContext = "fresh-boundary")

        useCase(source, LocalPaletteConfig(tenant = "Main")).execute(command())

        assertEquals(listOf("tenants:null", "tenant-palette:tenant-a:fresh-boundary"), source.calls)
    }

    @Test
    fun baseModeChecksDesignSystemThroughTenantsBeforeCatalog() = runTest {
        val source = FakeSource()

        useCase(source).execute(command(readContext = "pinned-boundary"))

        assertEquals(listOf("tenants:pinned-boundary", "base:hex"), source.calls)
    }

    @Test
    fun baseModeTakesBoundaryFromTenantsResponse() = runTest {
        val source = FakeSource(responseReadContext = "fresh-boundary")

        val result = useCase(source).execute(command())

        assertEquals("fresh-boundary", assertIs<FetchPaletteResult.Fetched>(result).readContext)
    }

    @Test
    fun baseModeFailsWithoutWritingWhenDesignSystemIsNotReadable() = runTest {
        val writes = mutableListOf<PaletteColors>()
        val source = FakeSource(tenants = RemoteThemeResult.Failed("Status: not found.", statusCode = 404))

        val result = useCase(source, writes = writes).execute(command())

        assertEquals("Status: not found.", assertIs<FetchPaletteResult.Failed>(result).message)
        assertEquals(listOf("tenants:null"), source.calls)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun anonymousBaseModeRequiresSignInWithoutRequests() = runTest {
        val writes = mutableListOf<PaletteColors>()
        val source = FakeSource()

        val result = useCase(source, writes = writes, credential = BackendCredential.Anonymous).execute(command())

        assertTrue(assertIs<FetchPaletteResult.Failed>(result).message.contains("requires sign-in"))
        assertTrue(source.calls.isEmpty())
        assertTrue(writes.isEmpty())
    }

    @Test
    fun anonymousBaseModeIsSkippedOnRequestWithoutRequestsAndWrites() = runTest {
        val writes = mutableListOf<PaletteColors>()
        val source = FakeSource()

        val result = useCase(source, writes = writes, credential = BackendCredential.Anonymous)
            .execute(command(skipBaseWithoutSignIn = true))

        assertTrue(assertIs<FetchPaletteResult.Skipped>(result).message.contains("requires sign-in"))
        assertTrue(source.calls.isEmpty())
        assertTrue(writes.isEmpty())
    }

    @Test
    fun skipRequestDoesNotAffectTenantModeOrSignedInBaseMode() = runTest {
        val tenantResult = useCase(
            FakeSource(),
            LocalPaletteConfig(tenant = "Main"),
            credential = BackendCredential.Anonymous,
        ).execute(command(skipBaseWithoutSignIn = true))
        val baseResult = useCase(FakeSource()).execute(command(skipBaseWithoutSignIn = true))

        assertEquals("Main", assertIs<FetchPaletteResult.Fetched>(tenantResult).source)
        assertEquals("base", assertIs<FetchPaletteResult.Fetched>(baseResult).source)
    }

    @Test
    fun anonymousTenantModeStillWorks() = runTest {
        val source = FakeSource()

        val result = useCase(source, LocalPaletteConfig(tenant = "Main"), credential = BackendCredential.Anonymous)
            .execute(command())

        assertEquals("Main", assertIs<FetchPaletteResult.Fetched>(result).source)
    }

    @Test
    fun serverFailureOtherThanNotFoundKeepsTheFileAndReportsTheMessage() = runTest {
        val writes = mutableListOf<PaletteColors>()
        val source = FakeSource(tenantPalette = RemoteThemeResult.Failed("Status: unavailable.", statusCode = 503))

        val result = useCase(source, LocalPaletteConfig(tenant = "Main"), writes).execute(command())

        assertEquals("Status: unavailable.", assertIs<FetchPaletteResult.Failed>(result).message)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun withoutConfigAndDestinationFailsBeforeNetwork() = runTest {
        val source = FakeSource()

        val result = useCase(source, selectedContext = context.copy(configPath = "")).execute(command())

        assertTrue(assertIs<FetchPaletteResult.Failed>(result).message.contains("--destination"))
        assertTrue(source.calls.isEmpty())
    }

    @Test
    fun flagOverridesConfigAndAliasIsResolved() = runTest {
        val source = FakeSource()

        val result = useCase(
            source,
            LocalPaletteConfig(tenant = "missing", aliases = mapOf("night" to "tenant-a")),
        ).execute(command(tenant = "night"))

        assertEquals("Main", assertIs<FetchPaletteResult.Fetched>(result).source)
    }

    @Test
    fun colorSpaceComesFromFlagOtherwiseHex() = runTest {
        val byDefault = FakeSource()
        val byFlag = FakeSource(base = OKLCH_ITEMS)

        val hex = useCase(byDefault).execute(command())
        val oklch = useCase(byFlag).execute(command(colorSpace = "oklch"))

        assertEquals(PaletteColorSpace.HEX, assertIs<FetchPaletteResult.Fetched>(hex).colorSpace)
        assertEquals(PaletteColorSpace.OKLCH, assertIs<FetchPaletteResult.Fetched>(oklch).colorSpace)
        assertEquals("base:hex", byDefault.calls.last())
        assertEquals("base:oklch", byFlag.calls.last())
    }

    @Test
    fun oklchPaletteIsWrittenAsReceived() = runTest {
        val writes = mutableListOf<PaletteColors>()

        useCase(FakeSource(base = OKLCH_ITEMS), writes = writes).execute(command(colorSpace = "oklch"))

        val ramp = writes.single().groups.single().ramps.single()
        assertEquals(mapOf(500 to "oklch(62.62% 0.2416 21.07)"), ramp.steps)
    }

    @Test
    fun unknownColorSpaceFailsBeforeCredentialsAndNetwork() = runTest {
        val source = FakeSource()
        val credentials = mutableListOf<String>()

        val result = useCase(source, credentialCalls = credentials).execute(command(colorSpace = "rgb"))

        val message = assertIs<FetchPaletteResult.Failed>(result).message
        assertTrue(message.contains("`rgb`") && message.contains("hex, oklch"), message)
        assertTrue(source.calls.isEmpty())
        assertTrue(credentials.isEmpty())
    }

    @Test
    fun themeWithOklchFailsBeforeCredentialsAndNetwork() = runTest {
        val cases = listOf(
            LocalPaletteConfig(tenant = "Main") to command(colorSpace = "oklch"),
            LocalPaletteConfig() to command(tenant = "Main", colorSpace = "oklch"),
        )
        for ((config, command) in cases) {
            val source = FakeSource()
            val credentials = mutableListOf<String>()
            val writes = mutableListOf<PaletteColors>()

            val result = useCase(source, config, writes, credentialCalls = credentials).execute(command)

            val message = assertIs<FetchPaletteResult.Failed>(result).message
            assertTrue(message.contains("Theme palettes are available only in hex"), message)
            assertTrue(source.calls.isEmpty())
            assertTrue(credentials.isEmpty())
            assertTrue(writes.isEmpty())
        }
    }

    @Test
    fun validateChecksColorSpaceWithoutCredentialsAndNetwork() = runTest {
        val source = FakeSource()
        val credentials = mutableListOf<String>()
        val withTheme = useCase(source, LocalPaletteConfig(tenant = "Main"), credentialCalls = credentials)
        val withoutTheme = useCase(source, credentialCalls = credentials)

        assertTrue(withTheme.validate(command(colorSpace = "oklch"))!!.contains("only in hex"))
        assertTrue(withoutTheme.validate(command(colorSpace = "rgb"))!!.contains("`rgb`"))
        assertEquals(null, withoutTheme.validate(command(colorSpace = "oklch")))
        assertEquals(null, withTheme.validate(command()))
        assertTrue(source.calls.isEmpty())
        assertTrue(credentials.isEmpty())
    }

    @Test
    fun serverWithoutOklchPaletteFailsWithoutWriting() = runTest {
        val hexAnswer = listOf(PaletteItem("p", "general", "red", 500, "#FF293E", "", ""))
        for (answer in listOf(hexAnswer, emptyList(), OKLCH_ITEMS + hexAnswer)) {
            val writes = mutableListOf<PaletteColors>()

            val result = useCase(FakeSource(base = answer), writes = writes).execute(command(colorSpace = "oklch"))

            assertTrue(assertIs<FetchPaletteResult.Failed>(result).message.contains("OKLCH palette"))
            assertTrue(writes.isEmpty())
        }
    }

    private fun command(
        readContext: String? = null,
        tenant: String? = null,
        colorSpace: String? = null,
        skipBaseWithoutSignIn: Boolean = false,
    ) = FetchPaletteCommand(
        apiKeyOverride = null,
        apiUrlOverride = null,
        tenant = tenant,
        readContext = readContext,
        colorSpace = colorSpace,
        skipBaseWithoutSignIn = skipBaseWithoutSignIn,
    )

    private fun useCase(
        source: FakeSource,
        config: LocalPaletteConfig = LocalPaletteConfig(),
        writes: MutableList<PaletteColors> = mutableListOf(),
        selectedContext: ProjectContext = context,
        credential: BackendCredential = BackendCredential.PersonalAccessToken("secret"),
        credentialCalls: MutableList<String> = mutableListOf(),
    ) = FetchPaletteUseCase(
        projectContextReader = object : ProjectContextReader {
            override fun requireContext(startingDirectory: String?): ProjectContextReadResult =
                ProjectContextReadResult.Found(selectedContext)
        },
        credentialProvider = object : CredentialProvider {
            override suspend fun resolve(
                apiUrl: ProjectApiUrl,
                projectKeyOverride: String?,
                credentialEnvName: CredentialEnvName,
            ): CredentialResult = credentialCalls.add(apiUrl.value).let { _ ->
                CredentialResult.Selected(
                    credential,
                    if (credential == BackendCredential.Anonymous) {
                        BackendCredentialType.ANONYMOUS
                    } else {
                        BackendCredentialType.PERSONAL_ACCESS_TOKEN
                    },
                )
            }
        },
        projectApiUrlProvider = ProjectApiUrlProvider { ProjectApiUrl("http://localhost:8080") },
        remotePaletteSource = source,
        localPaletteConfigReader = LocalPaletteConfigReader { _, _ -> LocalPaletteConfigResult.Read(config) },
        localPaletteWriter = LocalPaletteWriter { _, colors, _ ->
            writes += colors
            LocalPaletteWriteResult.Written("/work/.sdds/palette/colors.json")
        },
    )

    private companion object {
        val OKLCH_ITEMS = listOf(PaletteItem("p", "general", "red", 500, "oklch(62.62% 0.2416 21.07)", "", ""))
    }
}

private class FakeSource(
    private val responseReadContext: String? = null,
    private val tenants: RemoteThemeResult<List<Tenant>>? = null,
    private val base: List<PaletteItem> = listOf(PaletteItem("p", "general", "red", 500, "#FF293E", "", "")),
    private val tenantPalette: RemoteThemeResult<TenantPalette> = RemoteThemeResult.Success(
        TenantPalette(
            groups = listOf(TenantPaletteGroup("neutral", "Neutral", emptyList())),
            template = listOf(PaletteRamp("general", "red", mapOf(500 to "#FF293E"))),
        ),
    ),
) : RemotePaletteSource {
    val calls = mutableListOf<String>()

    override suspend fun fetchTenants(command: RemoteThemeCommand): RemoteThemeResult<List<Tenant>> {
        calls += "tenants:${command.readContext}"
        return tenants
            ?: RemoteThemeResult.Success(listOf(Tenant("tenant-a", "ds-a", "Main", null, "", "")), responseReadContext)
    }

    override suspend fun fetchBasePalette(
        command: RemoteThemeCommand,
        colorSpace: PaletteColorSpace,
    ): RemoteThemeResult<List<PaletteItem>> {
        calls += "base:${colorSpace.wireValue}"
        return RemoteThemeResult.Success(base)
    }

    override suspend fun fetchTenantPalette(command: RemoteTenantThemeCommand): RemoteThemeResult<TenantPalette> {
        calls += "tenant-palette:${command.tenantId}:${command.readContext}"
        return tenantPalette
    }
}
