package com.dsbuilder.frontend.cli

import com.dsbuilder.frontend.cli.feature.init.presentation.InitChoice
import com.dsbuilder.frontend.cli.feature.init.presentation.InitSelectionMenu
import com.dsbuilder.frontend.core.analytics.Analytics
import com.dsbuilder.frontend.core.analytics.AnalyticsEvent
import com.dsbuilder.frontend.core.analytics.AnalyticsFlushResult
import com.dsbuilder.frontend.core.analytics.AnalyticsValue
import com.dsbuilder.frontend.core.application.ClientRuntime
import com.dsbuilder.frontend.core.auth.AuthErrorCode
import com.dsbuilder.frontend.core.auth.AuthResult
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.auth.CredentialStore
import com.dsbuilder.frontend.core.auth.CredentialStoreLockException
import com.dsbuilder.frontend.core.auth.EnvironmentReader
import com.dsbuilder.frontend.core.auth.TokenClient
import com.dsbuilder.frontend.core.auth.TokenResponse
import com.dsbuilder.frontend.core.auth.UserSession
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClient
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResponse
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.core.network.MultipartFile
import com.dsbuilder.frontend.core.process.ProcessResult
import com.dsbuilder.frontend.core.process.ProcessRunner
import com.dsbuilder.frontend.core.workspace.CredentialReference
import com.dsbuilder.frontend.core.workspace.CredentialReferenceType
import com.dsbuilder.frontend.core.workspace.ProjectConfig
import com.dsbuilder.frontend.core.workspace.ProjectConfigCodec
import com.dsbuilder.frontend.core.workspace.ProjectConfigStore
import com.dsbuilder.frontend.core.workspace.ProjectConfigTenant
import com.dsbuilder.frontend.core.workspace.ProjectPaletteConfig
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.github.ajalt.mordant.terminal.Terminal
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer
import okio.Sink
import okio.buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DsBuilderCliTest {
    @Test fun analyticsTracksOnlyStartedLeafAndIsolatesFailures() = runTest {
        val events = mutableListOf<AnalyticsEvent>()
        val recorder = object : Analytics {
            override fun track(event: AnalyticsEvent) { events += event }
            override suspend fun flush(timeoutMillis: Long) = AnalyticsFlushResult.COMPLETED
            override fun close() = Unit
        }
        val cli = DsBuilderCli(
            fakeRuntime(),
            analyticsFactory = { channel, operations ->
                assertEquals("cli", channel)
                assertEquals(CLI_ANALYTICS_OPERATIONS, operations)
                recorder
            },
        )
        listOf(listOf("--help"), listOf("--version"), listOf("theme"), listOf("theme", "fetch", "--unknown")).forEach {
            cli.execute(it)
        }
        assertTrue(events.isEmpty())
        cli.execute(listOf("toolchain", "list"))
        cli.execute(listOf("theme", "fetch"))
        assertEquals(
            listOf("toolchain list", "theme fetch"),
            events.map {
                (it.properties.getValue("operation") as AnalyticsValue.Text).value
            },
        )
        assertEquals(
            listOf("success", "failure"),
            events.map {
                (it.properties.getValue("outcome") as AnalyticsValue.Text).value
            },
        )
        val baseline = DsBuilderCli(fakeRuntime()).execute(listOf("theme", "fetch"))
        val broken = DsBuilderCli(fakeRuntime(), analyticsFactory = { _, _ -> error("analytics down") })
            .execute(listOf("theme", "fetch"))
        assertEquals(baseline, broken)
    }

    @Test
    fun themeFetchRetainsMoreThanTwoHundredDefinitionsAndFiftyThemesWithoutPageParameters() = runTest {
        val fileSystem = initializedFileSystem()
        val tenants = (1..51).map { configTenant("tenant-$it").copy(name = "Theme $it") }
        val token = Json.parseToJsonElement(singleColorTokenResponse()).jsonArray.single().jsonObject
        val tokens = (1..205).map { index ->
            JsonObject(
                token + mapOf(
                    "id" to JsonPrimitive("token-$index"), "name" to JsonPrimitive("color.primary$index"),
                ),
            )
        }
        val value = Json.parseToJsonElement(nullableAndNonNullColorValuesResponse()).jsonArray.last().jsonObject
        val results = successfulThemeHttpResults().toMutableMap()
        results[
            "/api/projects/project-a/design-systems/" +
                "design-system-a/tenants",
        ] = AuthenticatedHttpResult.Success(
            Json.encodeToString(ListSerializer(ProjectConfigTenant.serializer()), tenants),
        )
        results["/api/projects/project-a/design-systems/design-system-a/tokens"] =
            AuthenticatedHttpResult.Success(JsonArray(tokens).toString())
        tenants.forEach { tenant ->
            val values = (1..205).map { index ->
                JsonObject(
                    value + mapOf(
                        "id" to JsonPrimitive("value-$index"), "tokenId" to JsonPrimitive("token-$index"),
                        "tenantId" to JsonPrimitive(tenant.id),
                    ),
                )
            }
            results["/api/projects/project-a/design-systems/design-system-a/tenants/${tenant.id}/token-values"] =
                AuthenticatedHttpResult.Success(JsonArray(values).toString())
        }
        val calls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "test-key"),
                httpResults = results,
                onGet = { calls += it },
            ),
        ).execute(listOf("theme", "fetch"))
        assertEquals(0, result.exitCode, result.output)
        val config = ProjectConfigCodec().decode(fileSystem.readText("/repo/.sdds/config.json"))
        assertEquals(51, config.tenants.size)
        config.tenants.forEach { tenant ->
            val meta = Json.parseToJsonElement(
                fileSystem.readText("/repo/${tenant.directoryPath}/meta.json"),
            ).jsonObject
            assertEquals(205, meta.getValue("tokens").jsonArray.size)
            assertTrue("name" in meta && "version" in meta)
        }
        assertTrue(calls.none { "limit=" in it || "cursor=" in it })
        assertEquals(51, calls.count { it.endsWith("/token-values") })
    }

    @Test
    fun componentsFetchRetainsMoreThanTwoHundredConfigurationsAndExistingFileFormat() = runTest {
        val fileSystem = initializedFileSystem()
        val components = (1..205).joinToString(",") {
            """{"componentName":"component$it","styleName":"default","config":{"invariants":{}}}"""
        }
        val response = """{"meta":{"name":"large","version":"1.0.0"},"components":[$components]}"""
        val calls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "test-key"),
                httpResults = successfulComponentHttpResults() + mapOf(
                    "/api/projects/project-a/design-systems/" +
                        "design-system-a/component-config/export" to AuthenticatedHttpResult.Success(response),
                ),
                onGet = { calls += it },
            ),
        ).execute(listOf("components", "fetch"))
        assertEquals(0, result.exitCode, result.output)
        (1..205).forEach { index ->
            val path = "/repo/.sdds/components/component${index}_default_config.json"
            assertTrue(fileSystem.exists(path), path)
            assertEquals(
                Json.parseToJsonElement("""{"bindings":[]}"""),
                Json.parseToJsonElement(fileSystem.readText(path)),
            )
        }
        assertEquals(listOf("/api/projects/project-a/design-systems/design-system-a/component-config/export"), calls)
    }

    @Test
    fun statusUsesProjectEnvForKeyAndApiUrl() = runTest {
        val fileSystem = initializedFileSystem()
        fileSystem.writeText(
            "/repo/.env",
            "DSBUILDER_PROJECT_A_API_KEY=project-secret\nDSBUILDER_API_URL=https://project.test",
        )
        val selected = mutableListOf<BackendCredential>()
        val urls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                onCredential = { selected += it },
                onCreate = { url, _ -> urls += url },
            ),
        ).execute(listOf("status"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(selected.all { it == BackendCredential.PersonalAccessToken("project-secret") })
        assertTrue(urls.all { it == "https://project.test" })
        assertFalse(result.output.contains("project-secret"))
    }

    @Test
    fun statusProcessEnvWinsOverProjectEnv() = runTest {
        val fileSystem = initializedFileSystem()
        fileSystem.writeText(
            "/repo/.env",
            "DSBUILDER_PROJECT_A_API_KEY=project-secret\nDSBUILDER_API_URL=https://project.test",
        )
        val selected = mutableListOf<BackendCredential>()
        val urls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf(
                    "DSBUILDER_PROJECT_A_API_KEY" to "process-secret",
                    "DSBUILDER_API_URL" to "https://process.test",
                ),
                onCredential = { selected += it },
                onCreate = { url, _ -> urls += url },
            ),
        ).execute(listOf("status"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(selected.all { it == BackendCredential.PersonalAccessToken("process-secret") })
        assertTrue(urls.all { it == "https://process.test" })
        assertFalse(result.output.contains("process-secret"))
    }

    @Test
    fun statusWithoutProjectContextExplainsLinkAfterLogin() = runTest {
        val runtime = fakeRuntime(
            credentialStore = testSessionStore(),
            tokenClient = testTokenClient(),
        )

        val result = DsBuilderCli(runtime).execute(listOf("status"))

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("--design-system"), result.output)
        assertTrue(result.output.contains("dsbuilder init"), result.output)
        assertFalse(result.output.contains("authentication is required"), result.output)
    }

    @Test
    fun explicitLinkSelectsHeadlessStatusWithUserSession() = runTest {
        val selected = mutableListOf<BackendCredential>()
        val runtime = fakeRuntime(
            credentialStore = testSessionStore(),
            tokenClient = testTokenClient(),
            httpResults = mapOf(
                "/api/projects/project-b" to AuthenticatedHttpResult.Success(
                    """{"id":"project-b","name":"Other project"}""",
                ),
                "/api/projects/project-b/design-systems/ds-b?version=2.0" to AuthenticatedHttpResult.Success(
                    """{"id":"internal-b","designSystemId":"ds-b","name":"Other DS","projectName":"Other project"}""",
                ),
            ),
            onCredential = { selected += it },
        )
        val link = "dsbuilder://projects/project-b/design-systems/ds-b?version=2.0&platform=compose"

        val result = DsBuilderCli(runtime).execute(listOf("status", "--design-system", link))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Project: Other project"))
        assertTrue(selected.all { it == BackendCredential.Bearer("access-token") })
    }

    @Test
    fun explicitLinkCanSelectHeadlessProjectKeyEnvironment() = runTest {
        val selected = mutableListOf<BackendCredential>()
        val runtime = fakeRuntime(
            environment = mapOf("CI_PROJECT_KEY" to "ci-secret"),
            httpResults = mapOf(
                "/api/projects/project-b" to AuthenticatedHttpResult.Success(
                    """{"id":"project-b","name":"Other project"}""",
                ),
                "/api/projects/project-b/design-systems/ds-b?version=2.0" to AuthenticatedHttpResult.Success(
                    """{"id":"internal-b","designSystemId":"ds-b","name":"Other DS","projectName":"Other project"}""",
                ),
            ),
            onCredential = { selected += it },
        )
        val link = "dsbuilder://projects/project-b/design-systems/ds-b?version=2.0&platform=compose"

        val result = DsBuilderCli(runtime).execute(
            listOf("status", "--design-system", link, "--api-key", "ci-secret"),
        )

        assertEquals(0, result.exitCode, result.output)
        assertTrue(selected.all { it == BackendCredential.PersonalAccessToken("ci-secret") })
        assertFalse(result.output.contains("ci-secret"))
    }

    @Test
    fun projectScopedHelpListsExplicitContextOptions() = runTest {
        val cli = DsBuilderCli(fakeRuntime())
        listOf(
            listOf("status"),
            listOf("docs", "publish"),
            listOf("theme", "fetch"),
            listOf("components", "push"),
            listOf("components", "fetch"),
        ).forEach { command ->
            val result = cli.execute(command + "--help")
            assertEquals(0, result.exitCode, result.output)
            assertTrue(result.output.contains("--design-system"), result.output)
            assertFalse(result.output.contains("--project-key-env"), result.output)
        }
    }

    @Test
    fun componentsPushAndFetchOfferThePlatformOption() = runTest {
        val cli = DsBuilderCli(fakeRuntime())
        listOf(listOf("components", "push"), listOf("components", "fetch")).forEach { command ->
            val result = cli.execute(command + "--help")
            assertEquals(0, result.exitCode, result.output)
            assertTrue(result.output.contains("--platform"), result.output)
        }
    }

    @Test
    fun componentsFetchAsksForThePlatformWhenTheConfigDeclaresSeveral() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo/src").apply {
            writeText(
                "/repo/.sdds/config.json",
                ProjectConfigCodec().encode(projectConfig().copy(platforms = listOf("compose", "android-view"))),
            )
        }
        val calls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf(
                    "DSBUILDER_API_URL" to "http://backend",
                    "DSBUILDER_PROJECT_A_API_KEY" to "secret-value",
                ),
                httpResults = successfulComponentHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("components", "fetch", "--to", "/custom-components"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("compose, android-view"), result.output)
        assertTrue(result.output.contains("--platform"), result.output)
        assertTrue(calls.isEmpty(), "запросы до выбора платформы: $calls")
    }

    @Test
    fun userSessionCanFetchThemeAndPublishDocsWithoutProjectKey() = runTest {
        val fileSystem = initializedFileSystem().apply {
            writeText(
                "/repo/.sdds/config.json",
                ProjectConfigCodec().encode(
                    projectConfig().copy(credential = CredentialReference(CredentialReferenceType.USER_SESSION)),
                ),
            )
            writeBytes("/.sdds/temp/docs-bundle.tar.gz", byteArrayOf(1))
        }
        val selected = mutableListOf<BackendCredential>()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "ignored-key"),
            httpResults = successfulThemeHttpResults() + (JOB_STATUS_PATH to jobStatus("published")),
            multipartResponse = AuthenticatedHttpResponse(200, """{"bundleId":"bundle-a","jobId":"job-a"}"""),
            credentialStore = testSessionStore(),
            tokenClient = testTokenClient(),
            onCredential = { selected += it },
        )

        val theme = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))
        val docs = DsBuilderCli(runtime).execute(listOf("docs", "publish"))

        assertEquals(0, theme.exitCode, theme.output)
        assertEquals(0, docs.exitCode, docs.output)
        assertTrue(selected.isNotEmpty())
        assertTrue(selected.all { it == BackendCredential.Bearer("access-token") })
    }

    @Test
    fun defaultInvocationReturnsHelpText() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(emptyList())

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Usage: dsbuilder"))
        assertTrue(result.output.contains("init"))
        assertTrue(result.output.contains("auth"))
        assertTrue(result.output.contains("status"))
        assertTrue(result.output.contains("theme"))
        assertTrue(result.output.contains("mcp"))
    }

    @Test
    fun authHelpDoesNotRequireProjectContextOrBackend() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(listOf("auth", "--help"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("login"), result.output)
        assertTrue(result.output.contains("status"), result.output)
        assertTrue(result.output.contains("logout"), result.output)
    }

    @Test
    fun credentialLockTimeoutIsPrintedWithoutUncaughtException() = runTest {
        val store = object : CredentialStore {
            override suspend fun read(apiUrl: String): UserSession? = throw CredentialStoreLockException("session.lock")
            override suspend fun save(session: UserSession) = Unit
            override suspend fun delete(apiUrl: String) = Unit
        }
        val result = DsBuilderCli(fakeRuntime(credentialStore = store)).execute(listOf("auth", "status"))
        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("timed out waiting for credential store lock"), result.output)
        assertTrue(result.output.contains("Stop other CLI/MCP processes"), result.output)
    }

    @Test
    fun authLoginRejectsPasswordArgumentBeforeParsing() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(
            listOf("auth", "login", "--username", "alice", "--password", "secret"),
        )

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("password login was removed"), result.output)
        assertFalse(result.output.contains("secret"), result.output)
    }

    @Test
    fun apiUrlOptionIsRejectedByNetworkCommands() = runTest {
        listOf(
            listOf("auth", "status"),
            listOf("auth", "logout"),
            listOf("mcp", "serve"),
            listOf("status"),
            listOf("theme", "fetch"),
            listOf("components", "fetch"),
            listOf("components", "push"),
            listOf("ds", "fetch"),
        ).forEach { command ->
            val result = DsBuilderCli(fakeRuntime()).execute(command + listOf("--api-url", "http://backend"))
            assertEquals(1, result.exitCode, result.output)
            assertTrue(result.output.contains("--api-url"), result.output)
        }
    }

    @Test
    fun mcpServeHelpDoesNotRequireProjectContextOrBackend() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(listOf("mcp", "serve", "--help"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Serve DS Builder MCP tools over stdio."), result.output)
        assertTrue(result.output.contains("--workspace"), result.output)
        assertFalse(result.output.contains("--api-url"), result.output)
    }

    @Test
    fun versionInvocationReturnsVersionText() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(listOf("--version"))

        assertEquals(0, result.exitCode)
        assertEquals("dsbuilder version $VERSION", result.output)
    }

    @Test
    fun docsPublishUploadsDefaultBundleAndPrintsAcceptedIdentifiers() = runTest {
        val fileSystem = initializedFileSystem()
        fileSystem.writeBytes("/.sdds/temp/docs-bundle.tar.gz", byteArrayOf(1, 2, 3))
        var uploadedPath = ""
        var uploadedFile: MultipartFile? = null
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                multipartResponse = AuthenticatedHttpResponse(
                    202,
                    """{"bundleId":"bundle-a","jobId":"job-a"}""",
                ),
                httpResults = mapOf(
                    JOB_STATUS_PATH to jobStatus(
                        "published",
                        """"publicationId":"pub-1","diagnostics":[{"level":"warning","code":"MISSING_LOCAL_LINK",""" +
                            """"message":"Local markdown link target is missing: cli.md",""" +
                            """"path":"content/quick_start.md"}]""",
                    ),
                ),
                onPost = { path, file ->
                    uploadedPath = path
                    uploadedFile = file
                },
            ),
        ).execute(listOf("docs", "publish"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Bundle ID: bundle-a"))
        assertTrue(result.output.contains("Job ID: job-a"))
        assertTrue(result.output.contains("Publication ID: pub-1"), result.output)
        assertTrue(result.output.contains("MISSING_LOCAL_LINK: Local markdown link target is missing: cli.md"))
        assertEquals("/api/projects/project-a/documentation/bundles", uploadedPath)
        assertEquals("bundle", uploadedFile!!.partName)
        assertEquals("docs-bundle.tar.gz", uploadedFile!!.fileName)
        assertEquals("application/gzip", uploadedFile!!.contentType)
    }

    @Test
    fun docsPublishFailsWhenProcessingFails() = runTest {
        val fileSystem = initializedFileSystem().apply {
            writeBytes("/.sdds/temp/docs-bundle.tar.gz", byteArrayOf(1))
        }
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                multipartResponse = AuthenticatedHttpResponse(202, """{"bundleId":"bundle-a","jobId":"job-a"}"""),
                httpResults = mapOf(
                    JOB_STATUS_PATH to jobStatus(
                        "failed",
                        """"failure":{"code":"DOCUMENTATION_VALIDATION_FAILED",""" +
                            """"message":"Invalid","retryable":false},""" +
                            """"diagnostics":[{"level":"error","code":"MISSING_LOCAL_ASSET","message":"Missing",""" +
                            """"path":"content/page.md"}]""",
                    ),
                ),
            ),
        ).execute(listOf("docs", "publish"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("DOCUMENTATION_VALIDATION_FAILED: Invalid"), result.output)
        assertTrue(result.output.contains("MISSING_LOCAL_ASSET: Missing (content/page.md)"), result.output)
    }

    @Test
    fun docsPublishNoWaitSkipsStatusAndDeniedStatusOnlyWarns() = runTest {
        val gets = mutableListOf<String>()
        fun runtime(results: Map<String, AuthenticatedHttpResult>) = fakeRuntime(
            fileSystem = initializedFileSystem().apply {
                writeBytes("/.sdds/temp/docs-bundle.tar.gz", byteArrayOf(1))
            },
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            multipartResponse = AuthenticatedHttpResponse(202, """{"bundleId":"bundle-a","jobId":"job-a"}"""),
            httpResults = results,
            onGet = { gets += it },
        )

        val noWait = DsBuilderCli(runtime(emptyMap())).execute(listOf("docs", "publish", "--no-wait"))
        assertEquals(0, noWait.exitCode, noWait.output)
        assertTrue(noWait.output.contains("Status: accepted"), noWait.output)
        assertTrue(gets.isEmpty())

        val denied = DsBuilderCli(
            runtime(mapOf(JOB_STATUS_PATH to AuthenticatedHttpResult.Failure("Status: forbidden.", 403))),
        ).execute(listOf("docs", "publish"))
        assertEquals(0, denied.exitCode, denied.output)
        assertTrue(denied.output.contains("cannot be read (HTTP 403)"), denied.output)
        assertEquals(listOf(JOB_STATUS_PATH), gets)
    }

    @Test
    fun docsPublishUsesOverridesAndFormatsStructuredFailure() = runTest {
        val fileSystem = initializedFileSystem()
        fileSystem.writeBytes("/custom.tar.gz", byteArrayOf(4, 5))
        var createdApiUrl = ""
        var createdApiKey = ""
        val result = DsBuilderCli(
            fakeRuntime(
                environment = mapOf("DSBUILDER_API_URL" to "https://override.example.com"),
                fileSystem = fileSystem,
                multipartResponse = AuthenticatedHttpResponse(
                    422,
                    """{"errors":[{"code":"INVALID_CONTENT","message":"Invalid bundle","path":"docs.json"}]}""",
                ),
                onCreate = { url, key ->
                    createdApiUrl = url
                    createdApiKey = key
                },
            ),
        ).execute(
            listOf(
                "docs",
                "publish",
                "--bundle",
                "/custom.tar.gz",
                "--api-key",
                "override-key",
            ),
        )

        assertEquals(1, result.exitCode)
        assertEquals("https://override.example.com", createdApiUrl)
        assertEquals("override-key", createdApiKey)
        assertTrue(result.output.contains("HTTP 422"))
        assertTrue(result.output.contains("INVALID_CONTENT"))
        assertTrue(result.output.contains("docs.json"))
    }

    @Test
    fun docsPublishRejectsMissingBundleBeforeRequest() = runTest {
        val fileSystem = initializedFileSystem()
        var posted = false
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                onPost = { _, _ -> posted = true },
            ),
        ).execute(listOf("docs", "publish"))

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("Bundle file was not found"))
        assertFalse(posted)
    }

    @Test
    fun docsPublishRejectsMissingProjectContextAndCredentialBeforeRequest() = runTest {
        var posted = false
        val missingContext = DsBuilderCli(
            fakeRuntime(onPost = { _, _ -> posted = true }),
        ).execute(listOf("docs", "publish"))
        val fileSystem = initializedFileSystem().apply {
            writeBytes("/.sdds/temp/docs-bundle.tar.gz", byteArrayOf(1))
        }
        val missingKey = DsBuilderCli(
            fakeRuntime(fileSystem = fileSystem, onPost = { _, _ -> posted = true }),
        ).execute(listOf("docs", "publish"))

        assertEquals(1, missingContext.exitCode)
        assertTrue(missingContext.output.contains("--design-system"))
        assertEquals(1, missingKey.exitCode)
        assertTrue(missingKey.output.contains("authentication is required"))
        assertFalse(posted)
    }

    @Test
    fun docsPublishUsesSafeFallbackForHttpAndTransportFailures() = runTest {
        val statuses = listOf(400, 401, 403, 413, 415, 503)
        statuses.forEach { status ->
            val fileSystem = initializedFileSystem().apply {
                writeBytes("/.sdds/temp/docs-bundle.tar.gz", byteArrayOf(1))
            }
            val result = DsBuilderCli(
                fakeRuntime(
                    fileSystem = fileSystem,
                    environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                    multipartResponse = AuthenticatedHttpResponse(status, "not-json-secret-body"),
                ),
            ).execute(listOf("docs", "publish"))

            assertEquals(1, result.exitCode)
            assertTrue(result.output.contains("HTTP $status"))
            assertFalse(result.output.contains("not-json-secret-body"))
            assertFalse(result.output.contains("secret-value"))
        }

        val transportFileSystem = initializedFileSystem().apply {
            writeBytes("/.sdds/temp/docs-bundle.tar.gz", byteArrayOf(1))
        }
        val transport = DsBuilderCli(
            fakeRuntime(
                fileSystem = transportFileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                onCreate = { _, _ -> error("network details") },
            ),
        ).execute(listOf("docs", "publish"))
        assertEquals(1, transport.exitCode)
        assertTrue(transport.output.contains("upload is unavailable"))
        assertFalse(transport.output.contains("network details"))
    }

    @Test
    fun initCommandCreatesConfigAndProtectsExistingConfig() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val cli = DsBuilderCli(fakeRuntime(fileSystem = fileSystem))

        val result = cli.execute(
            listOf(
                "init",
                "--project-id",
                "project-a",
                "--design-system-id",
                "design-system-a",
                "--api-key-env",
                "DSBUILDER_PROJECT_A_API_KEY",
            ),
        )
        val second = cli.execute(
            listOf(
                "init",
                "--project-id",
                "project-b",
                "--design-system-id",
                "design-system-b",
                "--api-key-env",
                "DSBUILDER_PROJECT_B_API_KEY",
            ),
        )
        val configText = fileSystem.readText("/repo/.sdds/config.json")

        assertEquals(0, result.exitCode)
        assertEquals(1, second.exitCode)
        assertTrue(second.output.contains("already exists"))
        assertTrue(configText.contains("project-a"))
        assertTrue(configText.contains("design-system-a"))
        assertTrue(configText.contains("DSBUILDER_PROJECT_A_API_KEY"))
        assertFalse(configText.contains("apiKey"))
        assertFalse(configText.contains("apiUrl"))
    }

    @Test
    fun initCommandUsesDefaultApiKeyEnvWhenOptionIsOmitted() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val cli = DsBuilderCli(fakeRuntime(fileSystem = fileSystem))

        val result = cli.execute(
            listOf("init", "--project-id", "project-a", "--design-system-id", "design-system-a"),
        )
        val configText = fileSystem.readText("/repo/.sdds/config.json")

        assertEquals(0, result.exitCode)
        assertTrue(configText.contains("project-a"))
        assertTrue(configText.contains("design-system-a"))
        assertTrue(configText.contains("DSBUILDER_API_KEY"))
        assertFalse(configText.contains("apiKey"))
        assertFalse(configText.contains("apiUrl"))
    }

    @Test
    fun anonymousInitUsesOnlyTheExplicitLinkAndPreservesOptionalVersion() = runTest {
        for (version in listOf(null, "1.2.3")) {
            val fileSystem = FakeFileSystem(currentDirectory = "/repo")
            val cli = DsBuilderCli(
                fakeRuntime(fileSystem = fileSystem, onCreate = { _, _ -> error("init must be offline") }),
            )
            val uri = "dsbuilder://projects/project-a/design-systems/system-a" +
                version?.let { "?version=$it" }.orEmpty()
            val result = cli.execute(listOf("init", "--design-system", uri))
            assertEquals(0, result.exitCode, result.output)
            val config = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/config.json")).jsonObject
            assertEquals("system-a", config.getValue("designSystemId").jsonPrimitive.content)
            assertEquals(version, config["version"]?.jsonPrimitive?.content)
            assertFalse("apiUrl" in config)
            assertFalse("apiKey" in config)
        }
    }

    @Test
    fun anonymousInitRejectsAmbiguousLinksWithoutNetworkOrPartialConfig() = runTest {
        val link = "dsbuilder://projects/project-a/design-systems/system-a?platform=compose"
        val conflictingArguments = listOf(
            listOf("--project-id", "other-project"),
            listOf("--design-system-id", "other-system"),
            listOf("--platform", "web"),
        )
        for (arguments in conflictingArguments) {
            val fileSystem = FakeFileSystem(currentDirectory = "/repo")
            val cli = DsBuilderCli(
                fakeRuntime(fileSystem = fileSystem, onCreate = { _, _ -> error("init must be offline") }),
            )
            val result = cli.execute(listOf("init", "--design-system", link) + arguments)
            assertEquals(1, result.exitCode, result.output)
            assertFalse(fileSystem.exists("/repo/.sdds/config.json"))
        }
    }

    @Test
    fun anonymousStatusReportsThePublicationWithoutReadingTheProject() = runTest {
        val calls = mutableListOf<String>()
        val selected = mutableListOf<BackendCredential>()
        val versionId = "550e8400-e29b-41d4-a716-446655440001"
        val metadata = """{
            "designSystemId":"system-a","version":"1.2.3","versionId":"$versionId","accessMode":"public"
        }
        """.trimIndent()
        val cli = DsBuilderCli(
            fakeRuntime(
                httpResults = mapOf(
                    "/api/projects/project-a/design-systems/system-a" to AuthenticatedHttpResult.Success(
                        """{"name":"Public system","projectName":"Project A"}""",
                        mapOf("x-ds-read-context" to metadata),
                    ),
                ),
                onGet = { calls += it },
                onCredential = { selected += it },
            ),
        )
        val result = cli.execute(
            listOf(
                "status",
                "--design-system",
                "dsbuilder://projects/project-a/design-systems/system-a",
            ),
        )
        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("public"), result.output)
        assertTrue(result.output.contains("1.2.3"), result.output)
        assertEquals(listOf("/api/projects/project-a/design-systems/system-a"), calls)
        assertTrue(selected.all { it == BackendCredential.Anonymous })
    }

    @Test
    fun statusCommandPrintsAuthorizedStatusWithoutSecret() = runTest {
        val fileSystem = initializedFileSystem()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a" to AuthenticatedHttpResult.Success(
                    """{"id":"project-a","name":"SDDS"}""",
                ),
                "/api/projects/project-a/design-systems/design-system-a" to AuthenticatedHttpResult.Success(
                    """{"id":"internal-id","designSystemId":"design-system-a","name":"sdds_cs","projectName":"SDDS"}""",
                ),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("status"))

        assertEquals(0, result.exitCode)
        assertTrue(result.output.contains("Project: SDDS"))
        assertTrue(result.output.contains("Design system: sdds_cs"))
        assertTrue(result.output.contains("Status: authorized"))
        assertFalse(result.output.contains("secret-value"))
    }

    @Test
    fun statusCommandMapsFailuresWithoutSecret() = runTest {
        val runtime = fakeRuntime(
            fileSystem = initializedFileSystem(),
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResult = AuthenticatedHttpResult.Failure("Status: forbidden. API key has no access to this project."),
        )

        val result = DsBuilderCli(runtime).execute(listOf("status"))

        assertEquals(1, result.exitCode)
        assertEquals("Status: forbidden. API key has no access to this project.", result.output)
        assertFalse(result.output.contains("secret-value"))
    }

    @Test
    fun statusCommandReadsOnlySelectedDesignSystem() = runTest {
        val calls = mutableListOf<String>()
        val runtime = fakeRuntime(
            fileSystem = initializedFileSystem(),
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a" to AuthenticatedHttpResult.Success(
                    """{"id":"project-a","name":"SDDS"}""",
                ),
                "/api/projects/project-a/design-systems/design-system-a" to AuthenticatedHttpResult.Success(
                    """{"id":"internal-id","designSystemId":"design-system-a","name":"sdds_cs","projectName":"SDDS"}""",
                ),
            ),
            onGet = { path -> calls += path },
        )

        DsBuilderCli(runtime).execute(listOf("status"))

        assertEquals(
            listOf(
                "/api/projects/project-a/design-systems/design-system-a",
            ),
            calls,
        )
        assertFalse(calls.contains("/api/projects"))
    }

    @Test
    fun commandErrorsAreDeterministicAndDoNotRequireRuntimeContext() = runTest {
        val runtime = fakeRuntime()

        val missingOption = DsBuilderCli(runtime).execute(listOf("init"))
        val unknown = DsBuilderCli(runtime).execute(listOf("unknown-command"))
        val help = DsBuilderCli(runtime).execute(listOf("--help"))

        assertEquals(1, missingOption.exitCode)
        assertTrue(missingOption.output.contains("--project-id"))
        assertEquals(1, unknown.exitCode)
        assertTrue(unknown.output.contains("unknown-command"))
        assertEquals(0, help.exitCode)
        assertTrue(help.output.contains("Usage: dsbuilder"))
    }

    @Test
    fun helpAndVersionDoNotRequireConfigOrCredentials() = runTest {
        val runtime = fakeRuntime(
            fileSystem = FakeFileSystem(currentDirectory = "/repo"),
            environment = emptyMap(),
            httpResult = AuthenticatedHttpResult.Failure("should not be called"),
        )

        val help = DsBuilderCli(runtime).execute(listOf("--help"))
        val version = DsBuilderCli(runtime).execute(listOf("--version"))

        assertEquals(0, help.exitCode)
        assertEquals(0, version.exitCode)
        assertEquals("dsbuilder version $VERSION", version.output)
    }

    @Test
    fun themeCommandHelpDoesNotRequireConfigOrCredentials() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(listOf("theme", "--help"))

        assertEquals(0, result.exitCode)
        assertTrue(result.output.contains("Usage: dsbuilder theme"))
        assertTrue(result.output.contains("fetch"))
        assertTrue(result.output.contains("alias"))
    }

    @Test
    fun themeAliasHelpDoesNotRequireConfigOrCredentials() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(listOf("theme", "alias", "--help"))

        assertEquals(0, result.exitCode)
        assertTrue(result.output.contains("Usage: dsbuilder theme alias"))
        assertTrue(result.output.contains("list"))
        assertTrue(result.output.contains("set"))
        assertTrue(result.output.contains("unset"))
    }

    @Test
    fun themeAliasListPrintsTenantsAndAliasesWithoutCredentials() = runTest {
        val fileSystem = initializedFileSystem()
        ProjectConfigStore(fileSystem).updateTenants(
            configPath = "/repo/.sdds/config.json",
            tenants = listOf(configTenant("tenant-a").copy(alias = "main")),
        )

        val result = DsBuilderCli(fakeRuntime(fileSystem = fileSystem)).execute(listOf("theme", "alias", "list"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Tenant: tenant-a"))
        assertTrue(result.output.contains("Name: SDDS CS"))
        assertTrue(result.output.contains("Alias: main"))
    }

    @Test
    fun themeAliasSetAndUnsetUpdateConfig() = runTest {
        val fileSystem = initializedFileSystem()
        ProjectConfigStore(fileSystem).updateTenants(
            configPath = "/repo/.sdds/config.json",
            tenants = listOf(configTenant("tenant-a")),
        )
        val cli = DsBuilderCli(fakeRuntime(fileSystem = fileSystem))

        val set = cli.execute(listOf("theme", "alias", "set", "--tenant-id", "tenant-a", "--alias", "main"))
        val afterSet = ProjectConfigCodec().decode(fileSystem.readText("/repo/.sdds/config.json"))
        val unset = cli.execute(listOf("theme", "alias", "unset", "main"))
        val afterUnset = ProjectConfigCodec().decode(fileSystem.readText("/repo/.sdds/config.json"))

        assertEquals(0, set.exitCode, set.output)
        assertEquals("Alias set: main -> tenant-a", set.output)
        assertEquals("main", afterSet.tenants.single().alias)
        assertEquals(0, unset.exitCode, unset.output)
        assertEquals("Alias unset: main", unset.output)
        assertEquals(null, afterUnset.tenants.single().alias)
        assertFalse(fileSystem.readText("/repo/.sdds/config.json").contains("apiUrl"))
    }

    @Test
    fun themeAliasValidationFailuresDoNotModifyConfig() = runTest {
        val fileSystem = initializedFileSystem()
        ProjectConfigStore(fileSystem).updateTenants(
            configPath = "/repo/.sdds/config.json",
            tenants = listOf(
                configTenant("tenant-a").copy(alias = "main"),
                configTenant("tenant-b"),
            ),
        )
        val cli = DsBuilderCli(fakeRuntime(fileSystem = fileSystem))
        val original = fileSystem.readText("/repo/.sdds/config.json")

        val blank = cli.execute(listOf("theme", "alias", "set", "--tenant-id", "tenant-a", "--alias", "   "))
        val missingTenant = cli.execute(
            listOf("theme", "alias", "set", "--tenant-id", "missing-tenant", "--alias", "other"),
        )
        val duplicate = cli.execute(listOf("theme", "alias", "set", "--tenant-id", "tenant-b", "--alias", "main"))
        val missingAlias = cli.execute(listOf("theme", "alias", "unset", "missing"))

        assertEquals(1, blank.exitCode)
        assertEquals("Error: Alias must not be blank.", blank.output)
        assertEquals(1, missingTenant.exitCode)
        assertEquals("Error: Tenant not found: missing-tenant.", missingTenant.output)
        assertEquals(1, duplicate.exitCode)
        assertEquals("Error: Alias already exists: main.", duplicate.output)
        assertEquals(1, missingAlias.exitCode)
        assertEquals("Error: Alias not found: missing.", missingAlias.output)
        assertEquals(original, fileSystem.readText("/repo/.sdds/config.json"))
    }

    @Test
    fun themeFetchParsesNullTokenValueAndReportsMissingValueWhenNoReplacementExists() = runTest {
        val runtime = fakeRuntime(
            fileSystem = initializedFileSystem(),
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success(tenantsResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tokens" to
                    AuthenticatedHttpResult.Success(
                        """
                            [
                              {
                                "id": "color-token",
                                "designSystemId": "design-system-a",
                                "name": "color.primary",
                                "type": "color",
                                "displayName": "Primary",
                                "description": "Primary color",
                                "enabled": true,
                                "createdAt": "2026-06-04T07:37:55.526Z",
                                "updatedAt": "2026-06-04T07:37:55.526Z"
                              }
                            ]
                        """.trimIndent(),
                    ),
                "/api/projects/project-a/design-systems/" +
                    "design-system-a/palette" to AuthenticatedHttpResult.Success(paletteResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values" to
                    AuthenticatedHttpResult.Success(
                        """
                            [
                              {
                                "id": "value-color",
                                "tokenId": "color-token",
                                "tenantId": "tenant-a",
                                "paletteId": "palette-a",
                                "platform": "web",
                                "mode": null,
                                "value": null,
                                "createdAt": "2026-06-04T07:37:55.526Z",
                                "updatedAt": "2026-06-04T07:37:55.526Z"
                              }
                            ]
                        """.trimIndent(),
                    ),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("Missing value"))
        assertFalse(result.output.contains("Cannot parse token values response"))
        assertFalse(result.output.contains("secret-value"))
    }

    @Test
    fun themeFetchIgnoresNullTokenValueRowsWhenNonNullValueExists() = runTest {
        val fileSystem = initializedFileSystem()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success(tenantsResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tokens" to
                    AuthenticatedHttpResult.Success(singleColorTokenResponse()),
                "/api/projects/project-a/design-systems/" +
                    "design-system-a/palette" to AuthenticatedHttpResult.Success(paletteResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values" to
                    AuthenticatedHttpResult.Success(nullableAndNonNullColorValuesResponse()),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(fileSystem.readText("/repo/.sdds/tenants/sdds_cs/web/web_color.json").contains("#171717F5"))
    }

    @Test
    fun themeFetchWritesColorResolvedByThemePalette() = runTest {
        val fileSystem = initializedFileSystem()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success(tenantsResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tokens" to
                    AuthenticatedHttpResult.Success(singleColorTokenResponse()),
                "/api/projects/project-a/design-systems/" +
                    "design-system-a/palette" to AuthenticatedHttpResult.Success(paletteResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values" to
                    AuthenticatedHttpResult.Success(
                        """
                            [
                              {
                                "id": "value-color",
                                "tokenId": "color-token",
                                "tenantId": "tenant-a",
                                "paletteId": null,
                                "platform": "web",
                                "mode": "light",
                                "value": ["#0A8F7ACC"],
                                "paletteRef": "[general.blue.100][0.8]",
                                "createdAt": "2026-06-04T07:37:55.526Z",
                                "updatedAt": "2026-06-04T07:37:55.526Z"
                              }
                            ]
                        """.trimIndent(),
                    ),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        val webColor = fileSystem.readText("/repo/.sdds/tenants/sdds_cs/web/web_color.json")
        assertTrue(webColor.contains("#0A8F7ACC"), webColor)
        assertFalse(webColor.contains("general.blue.100"), webColor)
    }

    @Test
    fun themeFetchUsesExpectedHttpPathsAndMapsParseFailuresWithoutSecret() = runTest {
        val calls = mutableListOf<String>()
        val parseFailureRuntime = fakeRuntime(
            fileSystem = initializedFileSystem(),
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success("""{"not":"an-array"}"""),
            ),
            onGet = { calls += it },
        )

        val result = DsBuilderCli(parseFailureRuntime).execute(listOf("theme", "fetch"))

        assertEquals(1, result.exitCode)
        assertEquals("Error: Cannot parse tenants response.", result.output)
        assertEquals(
            listOf("/api/projects/project-a/design-systems/design-system-a/tenants"),
            calls,
        )
        assertFalse(result.output.contains("secret-value"))
    }

    @Test
    fun themeFetchAcceptsBackendTenantsWithNullDescriptionAndExtraFields() = runTest {
        val fileSystem = initializedFileSystem()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success(
                        """
                            [
                              {
                                "id": "tenant-a",
                                "designSystemId": "design-system-a",
                                "name": "sdds_sbcom_default",
                                "description": null,
                                "colorConfig": {
                                  "dark": {
                                    "fillSaturation": 700,
                                    "strokeSaturation": 700
                                  },
                                  "light": {
                                    "fillSaturation": 700,
                                    "strokeSaturation": 700
                                  },
                                  "grayTone": "gray",
                                  "accentColor": "green"
                                },
                                "createdAt": "2026-04-16T08:27:54.689Z",
                                "updatedAt": "2026-04-16T08:27:54.689Z"
                              }
                            ]
                        """.trimIndent(),
                    ),
                "/api/projects/project-a/design-systems/design-system-a/tokens" to
                    AuthenticatedHttpResult.Success("[]"),
                "/api/projects/project-a/design-systems/" +
                    "design-system-a/palette" to AuthenticatedHttpResult.Success(paletteResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values" to
                    AuthenticatedHttpResult.Success("[]"),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))
        val config = ProjectConfigCodec().decode(fileSystem.readText("/repo/.sdds/config.json"))

        assertEquals(0, result.exitCode, result.output)
        assertEquals(null, config.tenants.single().description)
        assertEquals(".sdds/tenants/sdds_sbcom_default", config.tenants.single().directoryPath)
    }

    @Test
    fun themeFetchDoesNotPrintTokenValuesResponseBodyOnParseFailure() = runTest {
        val runtime = fakeRuntime(
            fileSystem = initializedFileSystem(),
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success(tenantsResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tokens" to
                    AuthenticatedHttpResult.Success("[]"),
                "/api/projects/project-a/design-systems/" +
                    "design-system-a/palette" to AuthenticatedHttpResult.Success(paletteResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values" to
                    AuthenticatedHttpResult.Success(
                        """{"error":"unexpected wrapper","apiKey":"secret-value"}""",
                    ),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("Cannot parse token values response"))
        assertFalse(result.output.contains("Response body:"))
        assertFalse(result.output.contains("unexpected wrapper"))
        assertFalse(result.output.contains("secret-value"))
    }

    @Test
    fun themeFetchDoesNotWritePartialFilesOnPaletteParseFailure() = runTest {
        val fileSystem = initializedFileSystem()
        val originalConfig = fileSystem.readText("/repo/.sdds/config.json")
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success(tenantsResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tokens" to
                    AuthenticatedHttpResult.Success("[]"),
                "/api/projects/project-a/design-systems/design-system-a/palette" to
                    AuthenticatedHttpResult.Success("""{"not":"an-array","apiKey":"secret-value"}"""),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))

        assertEquals(1, result.exitCode)
        assertEquals("Error: Cannot parse palette response.", result.output)
        assertFalse(fileSystem.exists("/repo/.sdds/tenants/palette.json"))
        assertFalse(fileSystem.exists("/repo/.sdds/tenants/sdds_cs/meta.json"))
        assertEquals(originalConfig, fileSystem.readText("/repo/.sdds/config.json"))
        assertFalse(result.output.contains("secret-value"))
    }

    @Test
    fun themeFetchWritesLocalFilesAndConfigTenants() = runTest {
        val fileSystem = initializedFileSystem()
        fileSystem.writeText("/repo/.sdds/sdds_cs/web/web_spacing.json", """{"stale":"value"}""")
        fileSystem.writeText("/repo/.sdds/stale_tenant/meta.json", """[{"stale":"tenant"}]""")
        ProjectConfigStore(fileSystem).updateTenants(
            configPath = "/repo/.sdds/config.json",
            tenants = listOf(
                configTenant("stale-tenant").copy(
                    name = "Stale Tenant",
                    directoryPath = ".sdds/stale_tenant",
                ),
            ),
        )
        val calls = mutableListOf<String>()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = successfulThemeHttpResults(),
            onGet = { calls += it },
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))
        val config = ProjectConfigCodec().decode(fileSystem.readText("/repo/.sdds/config.json"))
        val meta = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/tenants/sdds_cs/meta.json")).jsonObject
        val tokens = meta.getValue("tokens").jsonArray
        val typographyToken = tokens
            .single { it.jsonObject.getValue("id").jsonPrimitive.content == "typography-token" }
            .jsonObject
        val androidTypography = fileSystem.readText("/repo/.sdds/tenants/sdds_cs/android/android_typography.json")
        val iosColor = fileSystem.readText("/repo/.sdds/tenants/sdds_cs/ios/ios_color.json")
        val webColor = fileSystem.readText("/repo/.sdds/tenants/sdds_cs/web/web_color.json")

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Status: themes fetched"))
        assertEquals("tenant-a", config.tenants.single().id)
        assertEquals(".sdds/tenants/sdds_cs", config.tenants.single().directoryPath)
        assertEquals(".sdds/tenants/palette.json", config.palettePath)
        assertPaletteWritten(fileSystem)
        assertEquals("SDDS CS", meta.getValue("name").jsonPrimitive.content)
        assertEquals("latest", meta.getValue("version").jsonPrimitive.content)
        assertEquals(3, tokens.size)
        assertEquals("screen-s.header.h2.normal", typographyToken.getValue("name").jsonPrimitive.content)
        assertEquals(
            listOf("screen-s", "header", "h2", "normal"),
            typographyToken.getValue("tags").jsonArray.map { it.jsonPrimitive.content },
        )
        assertTrue(androidTypography.contains("fontSize"))
        assertTrue(iosColor.contains("#FFFFFF"))
        assertTrue(webColor.contains("#FFFFFF"))
        assertFalse(fileSystem.exists("/repo/.sdds/sdds_cs/web/web_spacing.json"))
        assertFalse(fileSystem.exists("/repo/.sdds/stale_tenant/meta.json"))
        assertFalse(fileSystem.readText("/repo/.sdds/config.json").contains("secret-value"))
        assertFalse(fileSystem.readText("/repo/.sdds/config.json").contains("apiUrl"))
        assertThemeFetchCalls(calls)
    }

    @Test
    fun themeFetchAcceptsNullTokenDisplayNameAndDescription() = runTest {
        val fileSystem = initializedFileSystem()
        val results = successfulThemeHttpResults().toMutableMap()
        val tokenPath = "/api/projects/project-a/design-systems/design-system-a/tokens"
        val response = tokensResponse()
            .replace("\"displayName\": \"iOS primary\"", "\"displayName\": null")
            .replace("\"description\": \"iOS primary color\"", "\"description\": null")
        assertTrue(response.contains("\"displayName\": null"))
        assertTrue(response.contains("\"description\": null"))
        results[tokenPath] = AuthenticatedHttpResult.Success(response)
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "test-key"),
                httpResults = results,
            ),
        ).execute(listOf("theme", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        val meta = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/tenants/sdds_cs/meta.json")).jsonObject
        val token = meta.getValue("tokens").jsonArray
            .single { it.jsonObject.getValue("id").jsonPrimitive.content == "ios-color-token" }.jsonObject
        assertEquals("color.ios.primary", token.getValue("displayName").jsonPrimitive.content)
        assertEquals("", token.getValue("description").jsonPrimitive.content)
    }

    @Test
    fun componentsFetchDoesNotRequestLegacyEndpointAndKeepsExistingSnapshot() = runTest {
        val fileSystem = initializedFileSystem()
        fileSystem.writeText("/repo/.sdds/component-configs.json", "old configs")
        val calls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulComponentHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("components", "fetch", "--to", "/custom-components"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(calls.none { it.contains("/legacy/") }, calls.toString())
        // Ранее скачанный снимок не трогается: удалить его — решение разработчика.
        assertEquals("old configs", fileSystem.readText("/repo/.sdds/component-configs.json"))
        assertFalse(result.output.contains("Component configs"), result.output)
        assertTrue(fileSystem.exists("/custom-components/meta.json"))
    }

    @Test
    fun componentsFetchPreservesLocalFilesWhenWebAdapterDownloadFails() = runTest {
        val webAdapterEndpoint = "/api/projects/project-a/design-systems/design-system-a/component-config/web-adapter"
        val failures = listOf(
            webAdapterEndpoint to AuthenticatedHttpResult.Failure("Error: unavailable"),
            webAdapterEndpoint to AuthenticatedHttpResult.Success("{\"items\":{}}"),
        )
        for (failure in failures) {
            val fileSystem = initializedFileSystem()
            val originalConfig = fileSystem.readText("/repo/.sdds/config.json")
            fileSystem.writeText("/repo/.sdds/tenants/sdds_cs/meta.json", "old theme")
            val result = DsBuilderCli(
                fakeRuntime(
                    fileSystem = fileSystem,
                    environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                    httpResults = successfulComponentHttpResults() + failure,
                ),
            ).execute(listOf("components", "fetch", "--platform", "react"))

            assertEquals(1, result.exitCode, failure.toString())
            assertFalse(fileSystem.exists("/repo/.sdds/components/meta.json"))
            assertEquals("old theme", fileSystem.readText("/repo/.sdds/tenants/sdds_cs/meta.json"))
            assertEquals(originalConfig, fileSystem.readText("/repo/.sdds/config.json"))
            assertFalse(fileSystem.exists("/repo/.sdds/tenants/palette.json"))
            assertFalse(result.output.contains("secret-value"))
        }
    }

    @Test
    fun componentsFetchUsesRuntimeOverrides() = runTest {
        val calls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                environment = mapOf("DSBUILDER_API_URL" to "https://api.example.com"),
                fileSystem = initializedFileSystem(),
                httpResults = successfulComponentHttpResults(),
                onGet = { calls += it },
                onCreate = { url, key ->
                    assertEquals("https://api.example.com", url)
                    assertEquals("override-key", key)
                },
            ),
        ).execute(listOf("components", "fetch", "--api-key", "override-key"))

        assertEquals(0, result.exitCode, result.output)
        assertEquals(listOf("/api/projects/project-a/design-systems/design-system-a/component-config/export"), calls)
    }

    @Test
    fun componentsFetchReportsComponentFileWriteFailure() = runTest {
        val analytics = RecordingClientAnalytics()
        val fileSystem = initializedFileSystem()
        fileSystem.writeFailurePath = "/repo/.sdds/web/web-adapter.json"
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulComponentHttpResults(),
            ),
            analyticsFactory = { _, _ -> analytics },
        ).execute(listOf("components", "fetch", "--platform", "react"))

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("Cannot write web adapter"), result.output)
        assertFalse(result.output.contains("Written to:"))
        assertEquals(1, analytics.events.size)
        assertEquals(AnalyticsValue.Text("components fetch"), analytics.events.single().properties["operation"])
        assertEquals(AnalyticsValue.Text("failure"), analytics.events.single().properties["outcome"])
    }

    @Test
    fun componentsFetchWritesComponentsSharingDefaultStyle() = runTest {
        val fileSystem = initializedFileSystem()
        val response = """
            {"meta":{"name":"qwe","version":"0.1.0"},"components":[
              {"componentName":"accordion","styleName":"default","config":{}},
              {"componentName":"badge","styleName":"default","config":{}},
              {"componentName":"button","styleName":"default","config":{}}
            ]}
        """.trimIndent()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = mapOf(
                    "/api/projects/project-a/design-systems/" +
                        "design-system-a/component-config/export" to AuthenticatedHttpResult.Success(response),
                ) + successfulComponentHttpResults().filterKeys { it.endsWith("/web-adapter") },
            ),
        ).execute(listOf("components", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        for (component in listOf("accordion", "badge", "button")) {
            assertTrue(fileSystem.exists("/repo/.sdds/components/${component}_default_config.json"))
        }
    }

    private fun successfulComponentHttpResults(): Map<String, AuthenticatedHttpResult> = mapOf(
        "/api/projects/project-a/design-systems/" +
            "design-system-a/component-config/export" to AuthenticatedHttpResult.Success(
                """{"meta":{"name":"SDDS CS","version":"latest"},"components":[]}""",
            ),
        "/api/projects/project-a/design-systems/" +
            "design-system-a/component-config/web-adapter" to AuthenticatedHttpResult.Success(
                "[]",
            ),
    )

    @Test
    fun headlessComponentsFetchWritesToExplicitDestination() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val credentials = mutableListOf<BackendCredential>()
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0&platform=compose"
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_API_URL" to "https://api.example.com", "CI_PROJECT_KEY" to "ci-secret"),
                httpResults = successfulComponentHttpResults().mapKeys { (path, _) -> "$path?version=1.0" },
                onCredential = { credentials += it },
            ),
        ).execute(
            listOf(
                "components", "fetch", "--design-system", link,
                "--api-key", "ci-secret", "--to", "/target/components",
                "--platform", "react",
            ),
        )

        assertEquals(0, result.exitCode, result.output)
        assertTrue(fileSystem.exists("/target/components/meta.json"))
        assertEquals("[]", fileSystem.readText("/target/components/web/web-adapter.json"))
        assertFalse(fileSystem.exists("/repo/.sdds/config.json"))
        assertEquals(2, credentials.size)
        assertTrue(credentials.all { it == BackendCredential.PersonalAccessToken("ci-secret") })
    }

    @Test
    fun dsFetchFetchesThemeThenComponentsWithTheSameContext() = runTest {
        val analytics = RecordingClientAnalytics()
        val fileSystem = initializedFileSystem()
        val calls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults() + successfulComponentHttpResults(),
                onGet = { calls += it },
            ),
            analyticsFactory = { _, _ -> analytics },
        ).execute(listOf("ds", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Status: themes fetched"), result.output)
        assertTrue(result.output.contains("Written to: /repo/.sdds/components"), result.output)
        assertTrue(result.output.contains("Status: palette fetched"), result.output)
        // Сначала тема, затем компоненты, затем палитра; без React web-адаптер не запрашивается.
        assertThemeFetchCalls(calls.take(4))
        assertEquals(
            listOf(
                "/api/projects/project-a/design-systems/design-system-a/component-config/export",
                "/api/projects/project-a/design-systems/design-system-a/tenants",
                PALETTE_CATALOG_PATH,
            ),
            calls.drop(4),
        )
        assertTrue(fileSystem.exists("/repo/.sdds/palette/colors.json"))
        assertFalse(result.output.contains("secret-value"))
        assertEquals(1, analytics.events.size)
        assertEquals(AnalyticsValue.Text("ds fetch"), analytics.events.single().properties["operation"])
        assertEquals(AnalyticsValue.Text("success"), analytics.events.single().properties["outcome"])
    }

    @Test
    fun dsFetchStopsWhenThemeFetchFails() = runTest {
        val calls = mutableListOf<String>()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = initializedFileSystem(),
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulComponentHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("ds", "fetch"))

        assertEquals(1, result.exitCode, result.output)
        assertFalse(result.output.contains("Written to:"), result.output)
        assertTrue(calls.none { it.contains("component-config") }, calls.toString())
    }

    @Test
    fun dsFetchFailsOnPaletteButKeepsThemeAndComponents() = runTest {
        val fileSystem = initializedFileSystem()
        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults() + successfulComponentHttpResults(),
                // Запись colors.json ломается только после компонентов: тема и компоненты к этому моменту записаны.
                onGet = { path ->
                    if (path.endsWith("/component-config/export")) {
                        fileSystem.writeFailurePath = "/repo/.sdds/palette/colors.json"
                    }
                },
            ),
        ).execute(listOf("ds", "fetch"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Cannot write palette"), result.output)
        assertTrue(fileSystem.exists("/repo/.sdds/tenants/palette.json"))
        assertTrue(fileSystem.exists("/repo/.sdds/components/meta.json"))
        assertFalse(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun paletteWriteOrReplaceFailureKeepsPreviousFileWithoutTemporaryFiles() = runTest {
        listOf<(FakeFileSystem) -> Unit>(
            { it.writeFailurePath = "/repo/.sdds/palette/colors.json" },
            { it.replaceFailurePath = "/repo/.sdds/palette/colors.json" },
        ).forEach { breakWrite ->
            val fileSystem = initializedFileSystem()
            fileSystem.createDirectories("/repo/.sdds/palette")
            fileSystem.writeText("/repo/.sdds/palette/colors.json", PREVIOUS_COLORS)
            breakWrite(fileSystem)

            val result = DsBuilderCli(
                fakeRuntime(
                    fileSystem = fileSystem,
                    environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                    httpResults = successfulThemeHttpResults(),
                ),
            ).execute(listOf("palette", "fetch"))

            assertEquals(1, result.exitCode, result.output)
            assertTrue(result.output.contains("Cannot write palette"), result.output)
            assertEquals(PREVIOUS_COLORS, fileSystem.readText("/repo/.sdds/palette/colors.json"))
            assertEquals(listOf("/repo/.sdds/palette/colors.json"), fileSystem.listFiles("/repo/.sdds/palette"))
        }
    }

    @Test
    fun paletteFetchLeavesNoTemporaryFiles() = runTest {
        val fileSystem = initializedFileSystem()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults(),
            ),
        ).execute(listOf("palette", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertEquals(listOf("/repo/.sdds/palette/colors.json"), fileSystem.listFiles("/repo/.sdds/palette"))
    }

    @Test
    fun publicDsFetchPassesThemeBoundaryToPalette() = runTest {
        val calls = mutableListOf<String>()
        val versionId = "550e8400-e29b-41d4-a716-446655440001"
        val metadata = """{
            "designSystemId":"design-system-a","version":"1.0.0","versionId":"$versionId","accessMode":"public"
        }
        """.trimIndent()
        val selected = (successfulThemeHttpResults() + successfulComponentHttpResults()).map { (path, response) ->
            val selectedPath = when {
                path.endsWith("/tenants") || path == PALETTE_CATALOG_PATH -> path
                else -> "$path?versionId=$versionId"
            }
            // Каталог не версионируется и заголовок границы не возвращает.
            val headers = if (path == PALETTE_CATALOG_PATH) emptyMap() else mapOf("x-ds-read-context" to metadata)
            selectedPath to (response as AuthenticatedHttpResult.Success).copy(headers = headers)
        }.toMap()
        val tenantsPath = "/api/projects/project-a/design-systems/design-system-a/tenants"
        val responses = selected + ("$tenantsPath?versionId=$versionId" to selected.getValue(tenantsPath))
        val fileSystem = initializedFileSystem()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = responses,
                onGet = { calls += it },
            ),
        ).execute(listOf("ds", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        // Палитра читает темы на границе темы, затем каталог без границы.
        assertEquals(
            listOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants?versionId=$versionId",
                PALETTE_CATALOG_PATH,
            ),
            calls.takeLast(2),
        )
        assertTrue(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun anonymousDsFetchSkipsBasePaletteAndKeepsPreviousFile() = runTest {
        val (fileSystem, calls, result) = anonymousDsFetch(extraArgs = emptyList())

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Palette: skipped, the base palette requires sign-in"), result.output)
        assertTrue(fileSystem.exists("/repo/.sdds/tenants/palette.json"))
        assertTrue(fileSystem.exists("/repo/.sdds/components/meta.json"))
        assertEquals(PREVIOUS_COLORS, fileSystem.readText("/repo/.sdds/palette/colors.json"))
        assertFalse(calls.any { it.startsWith(PALETTE_CATALOG_PATH) })
    }

    @Test
    fun anonymousDsFetchWithColorSpaceRequiresSignIn() = runTest {
        val (fileSystem, calls, result) = anonymousDsFetch(extraArgs = listOf("--color-space", "oklch"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Base palette requires sign-in"), result.output)
        assertTrue(fileSystem.exists("/repo/.sdds/tenants/palette.json"))
        assertTrue(fileSystem.exists("/repo/.sdds/components/meta.json"))
        assertEquals(PREVIOUS_COLORS, fileSystem.readText("/repo/.sdds/palette/colors.json"))
        assertFalse(calls.any { it.startsWith(PALETTE_CATALOG_PATH) })
    }

    @Test
    fun anonymousPaletteFetchStillRequiresSignIn() = runTest {
        val fileSystem = initializedFileSystem()

        val result = DsBuilderCli(fakeRuntime(fileSystem = fileSystem)).execute(listOf("palette", "fetch"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Base palette requires sign-in"), result.output)
        assertFalse(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    private suspend fun anonymousDsFetch(extraArgs: List<String>): Triple<FakeFileSystem, List<String>, CliResult> {
        val calls = mutableListOf<String>()
        val versionId = "550e8400-e29b-41d4-a716-446655440001"
        val metadata = """{
            "designSystemId":"design-system-a","version":"1.0.0","versionId":"$versionId","accessMode":"public"
        }
        """.trimIndent()
        val responses = (successfulThemeHttpResults() + successfulComponentHttpResults()).map { (path, response) ->
            val selectedPath = if (path.endsWith("/tenants")) path else "$path?versionId=$versionId"
            selectedPath to (response as AuthenticatedHttpResult.Success).copy(
                headers = mapOf("x-ds-read-context" to metadata),
            )
        }.toMap()
        val fileSystem = initializedFileSystem()
        fileSystem.createDirectories("/repo/.sdds/palette")
        fileSystem.writeText("/repo/.sdds/palette/colors.json", PREVIOUS_COLORS)

        val result = DsBuilderCli(
            fakeRuntime(fileSystem = fileSystem, httpResults = responses, onGet = { calls += it }),
        ).execute(listOf("ds", "fetch") + extraArgs)
        return Triple(fileSystem, calls, result)
    }

    @Test
    fun paletteFetchWritesBasePaletteAsOneGroup() = runTest {
        val fileSystem = initializedFileSystem()
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("palette", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Palette: base"), result.output)
        assertTrue(result.output.contains("Written to: /repo/.sdds/palette/colors.json"), result.output)
        assertEquals(
            listOf("/api/projects/project-a/design-systems/design-system-a/tenants", PALETTE_CATALOG_PATH),
            calls,
        )
        val colors = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/palette/colors.json")).jsonObject
        assertEquals(listOf("base"), colors.keys.toList())
        // Палитра целиком: растяжка каталога без ссылок токенов тоже в файле.
        assertEquals("#F5B800", colors["base"]!!.jsonObject["gold"]!!.jsonObject["500"]!!.jsonPrimitive.content)
        // В фикстуре две строки blue.100: как и в tenants/palette.json, побеждает последняя.
        assertEquals("#DFF2FF", colors["base"]!!.jsonObject["blue"]!!.jsonObject["100"]!!.jsonPrimitive.content)
        assertFalse(result.output.contains("secret-value"))
    }

    @Test
    fun paletteColorSpaceFlagFetchesOklchCatalogWithoutChangingConfig() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = null)
        val configBefore = fileSystem.readText("/repo/.sdds/config.json")
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults() + oklchCatalogHttpResult(),
                onGet = { calls += it },
            ),
        ).execute(listOf("palette", "fetch", "--color-space", "oklch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Palette: base (oklch)"), result.output)
        assertEquals(OKLCH_CATALOG_PATH, calls.last())
        val colors = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/palette/colors.json")).jsonObject
        assertEquals(
            "oklch(62.62% 0.2416 21.07)",
            colors["base"]!!.jsonObject["red"]!!.jsonObject["500"]!!.jsonPrimitive.content,
        )
        assertEquals(listOf("red", "violet"), colors["base"]!!.jsonObject.keys.toList())
        assertEquals(configBefore, fileSystem.readText("/repo/.sdds/config.json"))
    }

    @Test
    fun paletteColorSpaceFlagLastsOneRun() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = null)
        val calls = mutableListOf<String>()
        val cli = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults() + oklchCatalogHttpResult(),
                onGet = { calls += it },
            ),
        )

        assertEquals(0, cli.execute(listOf("palette", "fetch", "--color-space", "oklch")).exitCode)
        assertEquals(OKLCH_CATALOG_PATH, calls.last())
        val result = cli.execute(listOf("palette", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Palette: base (hex)"), result.output)
        assertEquals(PALETTE_CATALOG_PATH, calls.last())
    }

    @Test
    fun paletteColorSpaceFlagIsNotWrittenIntoCreatedConfig() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                credentialStore = testSessionStore(),
                tokenClient = testTokenClient(),
                httpResults = successfulThemeHttpResults().withVersionQuery() + oklchCatalogHttpResult(),
            ),
        ).execute(
            listOf("palette", "fetch", "--design-system", link, "--destination", "/target", "--color-space", "oklch"),
        )

        assertEquals(0, result.exitCode, result.output)
        assertTrue(fileSystem.readText("/target/.sdds/palette/colors.json").contains("oklch("))
        assertFalse(fileSystem.readText("/target/.sdds/config.json").contains("colorSpace"))
    }

    @Test
    fun unknownPaletteColorSpaceFailsBeforeRequests() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = null)
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("palette", "fetch", "--color-space", "rgb"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Unknown palette color space `rgb`. Use one of: hex, oklch."), result.output)
        assertTrue(calls.isEmpty())
        assertFalse(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun themePaletteInOklchFailsBeforeRequests() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = "main")
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = tenantPaletteHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("palette", "fetch", "--color-space", "oklch"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Theme palettes are available only in hex"), result.output)
        assertTrue(calls.isEmpty())
        assertFalse(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun oklchRequestToServerWithoutOklchPaletteWritesNothing() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = null)
        val oldServer = OKLCH_CATALOG_PATH to AuthenticatedHttpResult.Success(paletteCatalogResponse())

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults() + oldServer,
            ),
        ).execute(listOf("palette", "fetch", "--color-space", "oklch"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("does not provide the OKLCH palette"), result.output)
        assertFalse(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun dsFetchColorSpaceFlagFetchesOklchWithoutChangingConfig() = runTest {
        val fileSystem = initializedFileSystem()
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults() + successfulComponentHttpResults() +
                    oklchCatalogHttpResult(),
                onGet = { calls += it },
            ),
        ).execute(listOf("ds", "fetch", "--color-space", "oklch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Palette: base (oklch)"), result.output)
        assertEquals(OKLCH_CATALOG_PATH, calls.last())
        assertTrue(fileSystem.readText("/repo/.sdds/palette/colors.json").contains("oklch("))
        val config = fileSystem.readText("/repo/.sdds/config.json")
        assertFalse(config.contains("colorSpace") || config.contains("oklch"), config)
    }

    @Test
    fun dsFetchWithoutColorSpaceFlagFetchesHex() = runTest {
        val fileSystem = initializedFileSystem()
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = successfulThemeHttpResults() + successfulComponentHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("ds", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Palette: base (hex)"), result.output)
        assertEquals(PALETTE_CATALOG_PATH, calls.last())
    }

    @Test
    fun dsFetchRejectsPaletteArgumentsBeforeRequests() = runTest {
        val cases = listOf(
            ProjectPaletteConfig(tenant = "tenant-a") to "oklch" to "Theme palettes are available only in hex",
            null to "rgb" to "Unknown palette color space `rgb`",
        )
        for ((setup, expected) in cases) {
            val (palette, colorSpace) = setup
            val fileSystem = initializedFileSystem().apply { palette?.let { withPaletteConfig(it) } }
            val calls = mutableListOf<String>()

            val result = DsBuilderCli(
                fakeRuntime(
                    fileSystem = fileSystem,
                    environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                    httpResults = successfulThemeHttpResults() + successfulComponentHttpResults(),
                    onGet = { calls += it },
                ),
            ).execute(listOf("ds", "fetch", "--color-space", colorSpace))

            assertEquals(1, result.exitCode, result.output)
            assertTrue(result.output.contains(expected), result.output)
            assertFalse(result.output.contains("Status: themes fetched"), result.output)
            assertTrue(calls.isEmpty(), calls.toString())
            assertFalse(fileSystem.exists("/repo/.sdds/components/meta.json"))
            assertFalse(fileSystem.exists("/repo/.sdds/palette/colors.json"))
        }
    }

    @Test
    fun paletteFetchUsesThemeFromConfigAliasWithAllGroups() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = "main")
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = tenantPaletteHttpResults(),
                onGet = { calls += it },
            ),
        ).execute(listOf("palette", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Palette: SDDS CS"), result.output)
        assertEquals(
            listOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants",
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/palette",
            ),
            calls,
        )
        val colors = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/palette/colors.json")).jsonObject
        assertEquals(listOf("neutral", "accent", "Avatars"), colors.keys.toList())
        assertEquals("#24B23E", colors["neutral"]!!.jsonObject["green"]!!.jsonObject["500"]!!.jsonPrimitive.content)
        assertEquals("#00AA00", colors["accent"]!!.jsonObject["green"]!!.jsonObject["500"]!!.jsonPrimitive.content)
        assertEquals("#3AC152", colors["accent"]!!.jsonObject["green"]!!.jsonObject["400"]!!.jsonPrimitive.content)
        // Поле palette конфига переживает загрузку.
        val config = ProjectConfigCodec().decode(fileSystem.readText("/repo/.sdds/config.json"))
        assertEquals(ProjectPaletteConfig(tenant = "main"), config.palette)
    }

    @Test
    fun paletteTenantFlagOverridesConfig() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = "missing")

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = tenantPaletteHttpResults(),
            ),
        ).execute(listOf("palette", "fetch", "--tenant", "SDDS CS"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun unknownPaletteThemeFailsWithAvailableThemesAndWritesNothing() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = null)

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = tenantPaletteHttpResults(),
            ),
        ).execute(listOf("palette", "fetch", "--tenant", "dark"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Theme `dark` is not found. Available themes: SDDS CS."), result.output)
        assertFalse(fileSystem.exists("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun themeWithoutPaletteIsReportedAndExistingFileIsKept() = runTest {
        val fileSystem = paletteProjectFileSystem(paletteTenant = "main")
        fileSystem.writeText("/repo/.sdds/palette/colors.json", "{\"base\":{}}")

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResults = tenantPaletteHttpResults() + mapOf(
                    "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/palette" to
                        AuthenticatedHttpResult.Failure("Not found", statusCode = 404),
                ),
            ),
        ).execute(listOf("palette", "fetch"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Theme `SDDS CS` has no palette"), result.output)
        assertEquals("{\"base\":{}}", fileSystem.readText("/repo/.sdds/palette/colors.json"))
    }

    @Test
    fun paletteFetchRejectsDestinationInsideProject() = runTest {
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(fileSystem = initializedFileSystem(), onGet = { calls += it }),
        ).execute(listOf("palette", "fetch", "--destination", "/target"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("--destination is only supported"), result.output)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun paletteFetchWithLinkWritesIntoDestinationSdds() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                credentialStore = testSessionStore(),
                tokenClient = testTokenClient(),
                httpResults = successfulThemeHttpResults().withVersionQuery(),
            ),
        ).execute(listOf("palette", "fetch", "--design-system", link, "--destination", "/target"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(fileSystem.exists("/target/.sdds/palette/colors.json"))
        // Конфиг как у theme fetch --destination: palette generate в /target найдёт проект.
        val config = ProjectConfigCodec().decode(fileSystem.readText("/target/.sdds/config.json"))
        assertEquals("project-a", config.projectId)
        assertEquals("design-system-a", config.designSystemId)
    }

    @Test
    fun basePaletteFetchForUnreadableDesignSystemWritesNothing() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"
        val calls = mutableListOf<String>()

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                credentialStore = testSessionStore(),
                tokenClient = testTokenClient(),
                httpResults = successfulThemeHttpResults().withVersionQuery() + (
                    "/api/projects/project-a/design-systems/design-system-a/tenants?version=1.0.0" to
                        AuthenticatedHttpResult.Failure("Status: not found.", statusCode = 404)
                    ),
                onGet = { calls += it },
            ),
        ).execute(listOf("palette", "fetch", "--design-system", link, "--destination", "/target"))

        assertEquals(1, result.exitCode, result.output)
        assertFalse(fileSystem.exists("/target/.sdds/palette/colors.json"))
        assertFalse(fileSystem.exists("/target/.sdds/config.json"))
        assertFalse(calls.contains(PALETTE_CATALOG_PATH))
    }

    @Test
    fun paletteFetchReusesConfigOfTheSameDesignSystemInDestination() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            credentialStore = testSessionStore(),
            tokenClient = testTokenClient(),
            httpResults = successfulThemeHttpResults().withVersionQuery(),
        )

        val theme = DsBuilderCli(runtime).execute(
            listOf("theme", "fetch", "--design-system", link, "--destination", "/target"),
        )
        val configBefore = fileSystem.readText("/target/.sdds/config.json")
        val palette = DsBuilderCli(runtime).execute(
            listOf("palette", "fetch", "--design-system", link, "--destination", "/target"),
        )

        assertEquals(0, theme.exitCode, theme.output)
        assertEquals(0, palette.exitCode, palette.output)
        assertEquals(configBefore, fileSystem.readText("/target/.sdds/config.json"))
        assertTrue(fileSystem.exists("/target/.sdds/palette/colors.json"))
    }

    @Test
    fun paletteFetchRejectsConfigOfAnotherDesignSystemInDestination() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        fileSystem.writeText(
            "/target/.sdds/config.json",
            ProjectConfigCodec().encode(projectConfig().copy(designSystemId = "design-system-b")),
        )
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                credentialStore = testSessionStore(),
                tokenClient = testTokenClient(),
                httpResults = successfulThemeHttpResults().withVersionQuery(),
            ),
        ).execute(listOf("palette", "fetch", "--design-system", link, "--destination", "/target"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("belongs to another design system"), result.output)
        assertFalse(fileSystem.exists("/target/.sdds/palette/colors.json"))
    }

    @Test
    fun paletteFetchUsesPaletteSourceOfExistingDestinationConfig() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        fileSystem.writeText(
            "/target/.sdds/config.json",
            ProjectConfigCodec().encode(
                projectConfig().copy(
                    tenants = listOf(configTenant("tenant-a").copy(alias = "main")),
                    palette = ProjectPaletteConfig(tenant = "main"),
                ),
            ),
        )
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                credentialStore = testSessionStore(),
                tokenClient = testTokenClient(),
                httpResults = tenantPaletteHttpResults().mapKeys { (path, _) -> "$path?version=1.0.0" },
            ),
        ).execute(listOf("palette", "fetch", "--design-system", link, "--destination", "/target"))

        assertEquals(0, result.exitCode, result.output)
        // Тот же .sdds даёт ту же палитру, что и запуск внутри проекта: тема из palette.tenant по alias.
        assertTrue(result.output.contains("Palette: SDDS CS"), result.output)
        val colors = Json.parseToJsonElement(fileSystem.readText("/target/.sdds/palette/colors.json")).jsonObject
        assertEquals(listOf("neutral", "accent", "Avatars"), colors.keys.toList())
    }

    @Test
    fun dsFetchWithLinkWritesThemeComponentsAndPaletteIntoOneDestinationSdds() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(
            fakeRuntime(
                fileSystem = fileSystem,
                credentialStore = testSessionStore(),
                tokenClient = testTokenClient(),
                httpResults = (successfulThemeHttpResults() + successfulComponentHttpResults()).withVersionQuery(),
            ),
        ).execute(
            listOf(
                "ds",
                "fetch",
                "--design-system",
                link,
                "--destination",
                "/target",
                "--to",
                "/target/.sdds/components",
            ),
        )

        assertEquals(0, result.exitCode, result.output)
        assertTrue(fileSystem.exists("/target/.sdds/config.json"))
        assertTrue(fileSystem.exists("/target/.sdds/tenants/palette.json"))
        assertTrue(fileSystem.exists("/target/.sdds/components/meta.json"))
        assertTrue(fileSystem.exists("/target/.sdds/palette/colors.json"))
    }

    @Test
    fun paletteGenerateForComposeNamesTheCapability() = runTest {
        val result = DsBuilderCli(fakeRuntime(fileSystem = initializedFileSystem()))
            .execute(listOf("palette", "generate", "--platform", "compose"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("palette generation"), result.output)
    }

    @Test
    fun paletteGenerateHelpListsPlatformOutputAndTool() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(listOf("palette", "generate", "--help"))

        assertEquals(0, result.exitCode, result.output)
        listOf("--platform", "--output", "--tool").forEach { assertTrue(result.output.contains(it), result.output) }
    }

    @Test
    fun paletteGenerateRejectsUnknownPlatformBeforeReadingProject() = runTest {
        val result = DsBuilderCli(fakeRuntime()).execute(listOf("palette", "generate", "--platform", "flutter"))

        assertEquals(1, result.exitCode, result.output)
        assertFalse(result.output.contains("Project is not initialized"), result.output)
    }

    private fun FakeFileSystem.withPaletteConfig(palette: ProjectPaletteConfig): FakeFileSystem = apply {
        val codec = ProjectConfigCodec()
        writeText(
            "/repo/.sdds/config.json",
            codec.encode(codec.decode(readText("/repo/.sdds/config.json")).copy(palette = palette)),
        )
    }

    private fun oklchCatalogHttpResult(): Pair<String, AuthenticatedHttpResult> =
        OKLCH_CATALOG_PATH to AuthenticatedHttpResult.Success(
            """
                [
                  { "id": "o1", "type": "general", "shade": "red", "saturation": 500,
                    "value": "oklch(62.62% 0.2416 21.07)",
                    "createdAt": "2026-12-11T00:00:00", "updatedAt": "2026-12-11T00:00:00" },
                  { "id": "o2", "type": "general", "shade": "violet", "saturation": 500,
                    "value": "oklch(56.1% 0.2468 293.29)",
                    "createdAt": "2026-12-11T00:00:00", "updatedAt": "2026-12-11T00:00:00" }
                ]
            """.trimIndent(),
        )

    private fun paletteProjectFileSystem(paletteTenant: String?): FakeFileSystem {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo/src")
        fileSystem.writeText(
            "/repo/.sdds/config.json",
            ProjectConfigCodec().encode(
                projectConfig().copy(
                    tenants = listOf(configTenant("tenant-a").copy(alias = "main")),
                    palette = paletteTenant?.let { ProjectPaletteConfig(tenant = it) },
                ),
            ),
        )
        return fileSystem
    }

    private fun tenantPaletteHttpResults(): Map<String, AuthenticatedHttpResult> = mapOf(
        "/api/projects/project-a/design-systems/design-system-a/tenants" to
            AuthenticatedHttpResult.Success(tenantsResponse()),
        "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/palette" to
            AuthenticatedHttpResult.Success(
                """
                    {
                      "tenantId": "tenant-a", "editRevision": 3, "canEdit": true, "offBrand": true, "tokens": [],
                      "groups": [
                        { "id": "g1", "kind": "system", "systemKey": "neutral", "label": "Neutral", "ramps": [] },
                        { "id": "g2", "kind": "system", "systemKey": "accent", "label": "Accent", "ramps": [
                          { "slot": { "type": "general", "shade": "green" },
                            "source": { "type": "additional", "shade": "h190" },
                            "displayName": "Green", "origin": "template", "anchor": null, "added": false,
                            "modified": true, "linkedCount": 1,
                            "steps": [ { "step": 500, "value": "#00AA00", "templateValue": "#24B23E",
                                         "overridden": true, "linkedCount": 1 } ] }
                        ] },
                        { "id": "g3", "kind": "custom", "systemKey": null, "label": "Avatars", "ramps": [] }
                      ],
                      "template": [
                        { "type": "general", "shade": "green",
                          "steps": [ { "step": 500, "value": "#24B23E" }, { "step": 400, "value": "#3AC152" } ] }
                      ]
                    }
                """.trimIndent(),
            ),
    )

    private fun assertThemeFetchCalls(calls: List<String>) {
        assertEquals(
            listOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants",
                "/api/projects/project-a/design-systems/design-system-a/tokens",
                "/api/projects/project-a/design-systems/design-system-a/palette",
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values",
            ),
            calls,
        )
    }

    @Test
    fun themeFetchWithLinkWritesToExplicitDestinationWithoutLocalConfig() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            credentialStore = testSessionStore(),
            tokenClient = testTokenClient(),
            httpResults = successfulThemeHttpResults().withVersionQuery(),
        )
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(runtime).execute(
            listOf("theme", "fetch", "--design-system", link, "--destination", "/target"),
        )

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Config: /target/.sdds/config.json"), result.output)
        val config = ProjectConfigCodec().decode(fileSystem.readText("/target/.sdds/config.json"))
        assertEquals("project-a", config.projectId)
        assertEquals("design-system-a", config.designSystemId)
        assertEquals(CredentialReferenceType.AUTO, config.credential.type)
        assertEquals(listOf("compose"), config.platforms)
        assertTrue(fileSystem.exists("/target/.sdds/tenants/palette.json"))
        assertFalse(fileSystem.exists("/repo/.sdds/config.json"))
    }

    @Test
    fun themeFetchWithLinkRequiresDestinationBeforeBackendCall() = runTest {
        val calls = mutableListOf<String>()
        val runtime = fakeRuntime(onGet = { calls += it })
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch", "--design-system", link))

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("--destination"), result.output)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun themeFetchDoesNotOverwriteDestinationConfig() = runTest {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo")
        val existingConfig = ProjectConfigCodec().encode(projectConfig())
        fileSystem.writeText("/target/.sdds/config.json", existingConfig)
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            credentialStore = testSessionStore(),
            tokenClient = testTokenClient(),
            httpResults = successfulThemeHttpResults().withVersionQuery(),
        )
        val link = "dsbuilder://projects/project-a/design-systems/design-system-a?version=1.0.0&platform=compose"

        val result = DsBuilderCli(runtime).execute(
            listOf("theme", "fetch", "--design-system", link, "--destination", "/target"),
        )

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("already exists"), result.output)
        assertEquals(existingConfig, fileSystem.readText("/target/.sdds/config.json"))
        assertFalse(fileSystem.exists("/target/.sdds/tenants/palette.json"))
    }

    @Test
    fun themeFetchPreservesAliasForExistingTenantAndRemovesMissingTenantAlias() = runTest {
        val fileSystem = initializedFileSystem()
        ProjectConfigStore(fileSystem).updateTenants(
            configPath = "/repo/.sdds/config.json",
            tenants = listOf(
                configTenant("tenant-a").copy(alias = "main"),
                configTenant("removed-tenant").copy(alias = "removed"),
            ),
        )
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = successfulThemeHttpResults(),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))
        val updated = ProjectConfigCodec().decode(fileSystem.readText("/repo/.sdds/config.json"))

        assertEquals(0, result.exitCode, result.output)
        assertEquals("main", updated.tenants.single { it.id == "tenant-a" }.alias)
        assertFalse(updated.tenants.any { it.id == "removed-tenant" })
        assertFalse(fileSystem.readText("/repo/.sdds/config.json").contains("secret-value"))
        assertFalse(fileSystem.readText("/repo/.sdds/config.json").contains("apiUrl"))
    }

    @Test
    fun themeFetchTreatsBlankTokenValuesResponseAsEmptyListWhenTokensAreEmpty() = runTest {
        val fileSystem = initializedFileSystem()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
            httpResults = mapOf(
                "/api/projects/project-a/design-systems/design-system-a/tenants" to
                    AuthenticatedHttpResult.Success(tenantsResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tokens" to
                    AuthenticatedHttpResult.Success("[]"),
                "/api/projects/project-a/design-systems/" +
                    "design-system-a/palette" to AuthenticatedHttpResult.Success(paletteResponse()),
                "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values" to
                    AuthenticatedHttpResult.Success(""),
            ),
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Status: themes fetched"))
        val meta = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/tenants/sdds_cs/meta.json")).jsonObject

        assertEquals(0, meta.getValue("tokens").jsonArray.size)
        assertEquals("SDDS CS", meta.getValue("name").jsonPrimitive.content)
        assertEquals("latest", meta.getValue("version").jsonPrimitive.content)
    }

    @Test
    fun themeFetchMapsBackendAndCredentialFailuresWithoutSecret() = runTest {
        val backendFailure = DsBuilderCli(
            fakeRuntime(
                fileSystem = initializedFileSystem(),
                environment = mapOf("DSBUILDER_PROJECT_A_API_KEY" to "secret-value"),
                httpResult = AuthenticatedHttpResult.Failure(
                    "Status: forbidden. API key has no access to this project.",
                ),
            ),
        ).execute(listOf("theme", "fetch"))
        val credentialMissing = DsBuilderCli(
            fakeRuntime(
                fileSystem = initializedFileSystem(),
                httpResult = AuthenticatedHttpResult.Failure("Not found", statusCode = 404),
            ),
        ).execute(listOf("theme", "fetch"))

        assertEquals(1, backendFailure.exitCode)
        assertEquals("Status: forbidden. API key has no access to this project.", backendFailure.output)
        assertFalse(backendFailure.output.contains("secret-value"))
        assertEquals(1, credentialMissing.exitCode)
        assertTrue(credentialMissing.output.contains("dsbuilder auth login"), credentialMissing.output)
    }

    private fun assertPaletteWritten(fileSystem: FakeFileSystem) {
        val palette = Json.parseToJsonElement(fileSystem.readText("/repo/.sdds/tenants/palette.json")).jsonObject

        assertEquals("#DFF2FF", palette.getValue("blue").jsonObject.getValue("100").jsonPrimitive.content)
        assertEquals("#F8F8F8", palette.getValue("gray").jsonObject.getValue("50").jsonPrimitive.content)
    }

    private fun projectConfig(projectId: String = "project-a"): ProjectConfig = ProjectConfig(
        projectId = projectId,
        designSystemId = "design-system-a",
        platforms = listOf("compose"),
        credential = CredentialReference(
            type = CredentialReferenceType.ENV,
            name = "DSBUILDER_PROJECT_A_API_KEY",
        ),
    )

    private fun configTenant(id: String): ProjectConfigTenant = ProjectConfigTenant(
        id = id,
        designSystemId = "design-system-a",
        name = "SDDS CS",
        description = "Tenant",
        directoryPath = ".sdds/tenants/sdds_cs",
        createdAt = "2026-06-04T07:37:55.526Z",
        updatedAt = "2026-06-04T07:37:55.526Z",
    )

    @Test
    fun publicThemeFetchPinsFirstPublicationWithoutCredentialsOrCatalogRequests() = runTest {
        val calls = mutableListOf<String>()
        val credentials = mutableListOf<BackendCredential>()
        val versionId = "550e8400-e29b-41d4-a716-446655440001"
        val metadata = """{
            "designSystemId":"design-system-a","version":"1.0.0","versionId":"$versionId","accessMode":"public"
        }
        """.trimIndent()
        val responses = successfulThemeHttpResults().filterKeys { it != PALETTE_CATALOG_PATH }.map { (path, response) ->
            val selectedPath = if (path.endsWith("/tenants")) path else "$path?versionId=$versionId"
            selectedPath to (response as AuthenticatedHttpResult.Success).copy(
                headers = mapOf("x-ds-read-context" to metadata),
            )
        }.toMap()
        val fileSystem = initializedFileSystem()
        val runtime = fakeRuntime(
            fileSystem = fileSystem,
            httpResults = responses,
            onGet = { calls += it },
            onCredential = { credentials += it },
        )

        val result = DsBuilderCli(runtime).execute(listOf("theme", "fetch"))

        assertEquals(0, result.exitCode, result.output)
        assertEquals(responses.keys.toList(), calls)
        assertTrue(credentials.isNotEmpty())
        assertTrue(credentials.all { it == BackendCredential.Anonymous })
        assertPaletteWritten(fileSystem)
    }

    private fun successfulThemeHttpResults(): Map<String, AuthenticatedHttpResult> = mapOf(
        "/api/projects/project-a/design-systems/design-system-a/tenants" to AuthenticatedHttpResult.Success(
            tenantsResponse(),
        ),
        "/api/projects/project-a/design-systems/design-system-a/tokens" to AuthenticatedHttpResult.Success(
            tokensResponse(),
        ),
        "/api/projects/project-a/design-systems/design-system-a/palette" to AuthenticatedHttpResult.Success(
            paletteResponse(),
        ),
        "/api/projects/project-a/design-systems/design-system-a/tenants/tenant-a/token-values" to
            AuthenticatedHttpResult.Success(tokenValuesResponse()),
        PALETTE_CATALOG_PATH to AuthenticatedHttpResult.Success(paletteCatalogResponse()),
    )

    /** Каталог шире палитры ДС: в нём есть `gold`, на который токены не ссылаются. */
    private fun paletteCatalogResponse(): String = paletteResponse().trimEnd().removeSuffix("]") + """,
              {
                "id": "palette-gold-500",
                "type": "general",
                "shade": "gold",
                "saturation": 500,
                "value": "#F5B800",
                "createdAt": "2026-03-25T10:26:34.485Z",
                "updatedAt": "2026-04-09T08:25:46.365Z"
              }
            ]
    """.trimIndent()

    private fun tenantsResponse(): String = Json.encodeToString(
        ListSerializer(ProjectConfigTenant.serializer()),
        listOf(configTenant("tenant-a")),
    )

    private fun tokensResponse(): String =
        """
            [
              {
                "id": "typography-token",
                "designSystemId": "design-system-a",
                "name": "screen-s.header.h2.normal",
                "type": "typography",
                "displayName": "Header",
                "description": "Header typography",
                "enabled": true,
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              },
              {
                "id": "ios-color-token",
                "designSystemId": "design-system-a",
                "name": "color.ios.primary",
                "type": "color",
                "displayName": "iOS primary",
                "description": "iOS primary color",
                "enabled": true,
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              },
              {
                "id": "web-color-token",
                "designSystemId": "design-system-a",
                "name": "color.web.primary",
                "type": "color",
                "displayName": "Web primary",
                "description": "Web primary color",
                "enabled": true,
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              }
            ]
        """.trimIndent()

    private fun singleColorTokenResponse(): String =
        """
            [
              {
                "id": "color-token",
                "designSystemId": "design-system-a",
                "name": "color.primary",
                "type": "color",
                "displayName": "Primary",
                "description": "Primary color",
                "enabled": true,
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              }
            ]
        """.trimIndent()

    private fun nullableAndNonNullColorValuesResponse(): String =
        """
            [
              {
                "id": "value-color-null",
                "tokenId": "color-token",
                "tenantId": "tenant-a",
                "paletteId": null,
                "platform": "web",
                "mode": null,
                "value": null,
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              },
              {
                "id": "value-color",
                "tokenId": "color-token",
                "tenantId": "tenant-a",
                "paletteId": null,
                "platform": "web",
                "mode": "light",
                "value": ["#171717F5"],
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              }
            ]
        """.trimIndent()

    private fun paletteResponse(): String =
        """
            [
              {
                "id": "palette-blue-100-a",
                "type": "general",
                "shade": "blue",
                "saturation": 100,
                "value": "#EDF8FF",
                "createdAt": "2026-03-25T10:26:34.485Z",
                "updatedAt": "2026-04-09T08:25:46.365Z"
              },
              {
                "id": "palette-gray-50",
                "type": "general",
                "shade": "gray",
                "saturation": 50,
                "value": "#F8F8F8",
                "createdAt": "2026-03-25T10:26:34.485Z",
                "updatedAt": "2026-04-09T08:25:46.365Z"
              },
              {
                "id": "palette-blue-100-b",
                "type": "general",
                "shade": "blue",
                "saturation": 100,
                "value": "#DFF2FF",
                "createdAt": "2026-03-25T10:26:34.485Z",
                "updatedAt": "2026-04-09T08:25:46.365Z"
              }
            ]
        """.trimIndent()

    private fun tokenValuesResponse(): String =
        """
            [
              {
                "id": "value-typography",
                "tokenId": "typography-token",
                "tenantId": "tenant-a",
                "paletteId": "palette-a",
                "platform": "android",
                "mode": null,
                "value": [{"fontSize": "16"}],
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              },
              {
                "id": "value-ios-color",
                "tokenId": "ios-color-token",
                "tenantId": "tenant-a",
                "paletteId": "palette-a",
                "platform": "ios",
                "mode": "light",
                "value": ["#FFFFFF"],
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              },
              {
                "id": "value-web-color",
                "tokenId": "web-color-token",
                "tenantId": "tenant-a",
                "paletteId": "palette-a",
                "platform": "web",
                "mode": "light",
                "value": ["#FFFFFF"],
                "createdAt": "2026-06-04T07:37:55.526Z",
                "updatedAt": "2026-06-04T07:37:55.526Z"
              }
            ]
        """.trimIndent()

    private fun initializedFileSystem(): FakeFileSystem {
        val fileSystem = FakeFileSystem(currentDirectory = "/repo/src")
        fileSystem.writeText("/repo/.sdds/config.json", ProjectConfigCodec().encode(projectConfig()))
        return fileSystem
    }

    @Test
    fun interactiveInitSelectsProjectThenItsSystemsUsingUserSessionDespiteProjectKey() = runTest {
        val fs = FakeFileSystem(currentDirectory = "/repo")
        val events = mutableListOf<String>()
        val credentials = mutableListOf<BackendCredential>()
        val menu = object : InitSelectionMenu {
            override fun supported(terminal: Terminal) = true
            override fun select(
                terminal: Terminal,
                title: String,
                choices: List<InitChoice>,
            ): String {
                events += "menu:${choices.map { it.id }}"
                return choices.last().id
            }
            override fun selectMultiple(terminal: Terminal, title: String, choices: List<InitChoice>): List<String> =
                error("Explicit --platform must skip platform menu")
        }
        val runtime = fakeRuntime(
            fileSystem = fs,
            environment = mapOf("DSBUILDER_API_KEY" to "ignored-key"),
            credentialStore = testSessionStore(),
            tokenClient = testTokenClient(),
            onCredential = { credentials += it },
            onGet = { events += it },
            httpResults = mapOf(
                "/api/projects" to AuthenticatedHttpResult.Success(
                    """[{"id":"p1","name":"Same"},{"id":"p2","name":"Same","description":"second"}]""",
                ),
                "/api/projects/p2/design-systems" to AuthenticatedHttpResult.Success(
                    """[{"id":"s2","name":"System","description":"chosen"}]""",
                ),
            ),
        )
        val result = DsBuilderCli(runtime, menu).execute(listOf("init", "--platform", "swiftui"))
        assertEquals(0, result.exitCode, result.output)
        assertEquals(
            listOf(
                "/api/projects",
                "menu:[p1, p2]",
                "/api/projects/p2/design-systems",
                "menu:[s2]",
            ),
            events,
        )
        assertTrue(credentials.all { it == BackendCredential.PersonalAccessToken("ignored-key") })
        val config = ProjectConfigCodec().decode(fs.readText("/repo/.sdds/config.json"))
        assertEquals("p2", config.projectId)
        assertEquals("s2", config.designSystemId)
        assertEquals(CredentialReferenceType.AUTO, config.credential.type)
        assertEquals(listOf("swiftui"), config.platforms)
        assertFalse(fs.readText("/repo/.sdds/config.json").contains("access-token"))
    }

    @Test
    fun interactiveInitHandlesPartialIdsCancellationEmptyListsAndMembershipWithoutWritingConfig() = runTest {
        for (scenario in listOf("cancel", "empty", "foreign", "no-session", "closed")) {
            val fs = FakeFileSystem(currentDirectory = "/repo")
            val calls = mutableListOf<String>()
            val menu = object : InitSelectionMenu {
                override fun supported(terminal: Terminal) = true
                override fun select(
                    terminal: Terminal,
                    title: String,
                    choices: List<InitChoice>,
                ): String? {
                    if (scenario == "closed") throw IllegalStateException("fixture EOF")
                    return null
                }
                override fun selectMultiple(
                    terminal: Terminal,
                    title: String,
                    choices: List<InitChoice>,
                ): List<String> = error("Platform menu must not run after failed selection")
            }
            val runtime = fakeRuntime(
                fileSystem = fs,
                credentialStore = if (scenario == "no-session") null else testSessionStore(),
                tokenClient = testTokenClient(),
                onGet = { calls += it },
                httpResults = mapOf(
                    "/api/projects/p1/design-systems" to AuthenticatedHttpResult.Success(
                        if (scenario == "empty") "[]" else """[{"id":"s1","name":"One"}]""",
                    ),
                    "/api/projects" to AuthenticatedHttpResult.Success("""[{"id":"p1","name":"One"}]"""),
                ),
            )
            val args = if (scenario == "foreign") {
                listOf("init", "--design-system-id", "foreign")
            } else {
                listOf("init", "--project-id", "p1")
            }
            val analytics = RecordingClientAnalytics()
            val result = DsBuilderCli(runtime, menu, analyticsFactory = { _, _ -> analytics }).execute(args)
            val expected = if (scenario in setOf("cancel", "closed", "foreign")) "cancelled" else "failure"
            assertEquals(AnalyticsValue.Text(expected), analytics.events.single().properties["outcome"], scenario)
            assertEquals(1, result.exitCode, scenario)
            assertFalse(fs.exists("/repo/.sdds/config.json"), scenario)
            if (scenario != "foreign") assertFalse("/api/projects" in calls)
            if (scenario == "no-session") assertTrue(result.output.contains("auth login"))
        }
    }

    @Test
    fun interactiveInitChecksExistingConfigBeforeNetworkAndHonorsExplicitEnv() = runTest {
        val fs = FakeFileSystem(currentDirectory = "/repo")
        fs.writeText("/repo/.sdds/config.json", ProjectConfigCodec().encode(projectConfig()))
        val runtime = fakeRuntime(fileSystem = fs, onGet = { error("No network before config check") })
        val result = DsBuilderCli(runtime).execute(listOf("init"))
        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("already exists"))
        val fresh = FakeFileSystem(currentDirectory = "/repo")
        val menu = object : InitSelectionMenu {
            override fun supported(terminal: Terminal) = true
            override fun select(
                terminal: Terminal,
                title: String,
                choices: List<InitChoice>,
            ) = choices.single().id
            override fun selectMultiple(terminal: Terminal, title: String, choices: List<InitChoice>): List<String> =
                listOf("compose")
        }
        val selected = DsBuilderCli(
            fakeRuntime(
                fileSystem = fresh,
                credentialStore = testSessionStore(),
                tokenClient = testTokenClient(),
                httpResult = AuthenticatedHttpResult.Success("""[{"id":"s1","name":"One"}]"""),
            ),
            menu,
        )
            .execute(listOf("init", "--project-id", "p1", "--api-key-env", "CUSTOM_KEY"))
        assertEquals(0, selected.exitCode, selected.output)
        assertEquals(
            CredentialReference(CredentialReferenceType.AUTO, "CUSTOM_KEY"),
            ProjectConfigCodec().decode(fresh.readText("/repo/.sdds/config.json")).credential,
        )
        assertEquals(
            listOf("compose"),
            ProjectConfigCodec().decode(fresh.readText("/repo/.sdds/config.json")).platforms,
        )
    }

    @Test
    fun interactiveInitAllowsSkippingPlatformsAndCancellingBeforeConfigWrite() = runTest {
        for (selection in listOf<List<String>?>(emptyList(), null)) {
            val fs = FakeFileSystem(currentDirectory = "/repo")
            val menu = object : InitSelectionMenu {
                override fun supported(terminal: Terminal) = true
                override fun select(terminal: Terminal, title: String, choices: List<InitChoice>) = choices.single().id
                override fun selectMultiple(
                    terminal: Terminal,
                    title: String,
                    choices: List<InitChoice>,
                ): List<String>? {
                    assertEquals(listOf("compose", "android-view", "swiftui", "react"), choices.map { it.id })
                    return selection
                }
            }
            val result = DsBuilderCli(
                fakeRuntime(
                    fileSystem = fs,
                    credentialStore = testSessionStore(),
                    tokenClient = testTokenClient(),
                    httpResult = AuthenticatedHttpResult.Success("""[{"id":"s1","name":"One"}]"""),
                ),
                menu,
            ).execute(listOf("init", "--project-id", "p1"))
            if (selection == null) {
                assertEquals(1, result.exitCode)
                assertFalse(fs.exists("/repo/.sdds/config.json"))
            } else {
                assertEquals(0, result.exitCode, result.output)
                assertEquals(emptyList(), ProjectConfigCodec().decode(fs.readText("/repo/.sdds/config.json")).platforms)
            }
        }
    }

    private fun fakeRuntime(
        fileSystem: FakeFileSystem = FakeFileSystem(currentDirectory = "/repo"),
        environment: Map<String, String> = emptyMap(),
        httpResult: AuthenticatedHttpResult = AuthenticatedHttpResult.Success("""{"name":"default"}"""),
        httpResults: Map<String, AuthenticatedHttpResult> = emptyMap(),
        onGet: (String) -> Unit = { _ -> },
        multipartResponse: AuthenticatedHttpResponse = AuthenticatedHttpResponse(503, ""),
        onPost: (String, MultipartFile) -> Unit = { _, _ -> },
        onCreate: (String, String) -> Unit = { _, _ -> },
        credentialStore: CredentialStore? = null,
        tokenClient: TokenClient? = null,
        onCredential: (BackendCredential) -> Unit = {},
    ): ClientRuntime = ClientRuntime(
        fileSystem = fileSystem,
        environmentReader = EnvironmentReader { name ->
            if (name == "DSBUILDER_ANALYTICS_DISABLED") "1" else environment[name]
        },
        httpClientFactory = FakeAuthenticatedHttpClientFactory(
            httpResult,
            httpResults,
            onGet,
            multipartResponse,
            onPost,
            onCreate,
            onCredential,
        ),
        processRunner = ProcessRunner { ProcessResult(exitCode = 0, output = "") },
    ).let { runtime ->
        runtime.copy(
            credentialStore = credentialStore ?: runtime.credentialStore,
            tokenClient = tokenClient ?: runtime.tokenClient,
        )
    }

    private fun testSessionStore(): CredentialStore = object : CredentialStore {
        override suspend fun read(apiUrl: String): UserSession = UserSession(
            schemaVersion = 2,
            apiUrl = apiUrl,
            username = "user@example.com",
            refreshToken = "refresh-token",
            refreshExpiresAt = 999,
            updatedAt = 1,
        )
        override suspend fun save(session: UserSession) = Unit
        override suspend fun delete(apiUrl: String) = Unit
    }

    private fun testTokenClient(): TokenClient = object : TokenClient {
        override suspend fun exchangeCode(
            apiUrl: String,
            code: String,
            verifier: String,
            redirectUri: String,
        ): AuthResult<TokenResponse> =
            AuthResult.Failed(AuthErrorCode.AUTH_REQUIRED, "Unavailable")
        override suspend fun refresh(apiUrl: String, refreshToken: String): AuthResult<TokenResponse> =
            AuthResult.Success(TokenResponse("access-token", "refresh-token", 999))
        override suspend fun logout(apiUrl: String, refreshToken: String): AuthResult<Unit> =
            AuthResult.Failed(AuthErrorCode.AUTH_REQUIRED, "Unavailable")
    }
}

private class FakeAuthenticatedHttpClientFactory(
    private val result: AuthenticatedHttpResult,
    private val results: Map<String, AuthenticatedHttpResult>,
    private val onGet: (String) -> Unit,
    private val multipartResponse: AuthenticatedHttpResponse,
    private val onPost: (String, MultipartFile) -> Unit,
    private val onCreate: (String, String) -> Unit,
    private val onCredential: (BackendCredential) -> Unit,
) : AuthenticatedHttpClientFactory {
    override fun create(apiUrl: String, credential: BackendCredential): AuthenticatedHttpClient {
        onCredential(credential)
        return when (credential) {
            is BackendCredential.PersonalAccessToken -> create(apiUrl, credential.value)
            is BackendCredential.Bearer -> create(apiUrl, "")
            is BackendCredential.ServiceToken -> create(apiUrl, "")
            BackendCredential.Anonymous -> create(apiUrl, "")
        }
    }
    override fun create(
        apiUrl: String,
        apiKey: String,
    ): AuthenticatedHttpClient {
        onCreate(apiUrl, apiKey)
        return object : AuthenticatedHttpClient {
            override suspend fun get(path: String): AuthenticatedHttpResult {
                onGet(path)
                return results[path] ?: result
            }

            override suspend fun post(path: String, body: String): AuthenticatedHttpResult {
                onGet(path)
                return results[path] ?: result
            }

            override suspend fun postMultipart(path: String, file: MultipartFile): AuthenticatedHttpResponse {
                onPost(path, file)
                return multipartResponse
            }
        }
    }
}

private class FakeFileSystem(
    private val currentDirectory: String,
) : WorkspaceFileSystem {
    private val files = mutableMapOf<String, ByteArray>()
    private val directories = mutableSetOf<String>()

    /** Запись ломается для этого пути и временных файлов рядом с ним (`<path>.<суффикс>.tmp`). */
    var writeFailurePath: String? = null
    var replaceFailurePath: String? = null

    override fun currentWorkingDirectory(): String = normalize(currentDirectory)

    override fun parent(path: String): String? {
        val normalized = normalize(path)
        if (normalized == "/") {
            return null
        }
        return normalized.substringBeforeLast("/", missingDelimiterValue = "")
            .ifBlank { "/" }
            .takeUnless { it == normalized }
    }

    override fun resolve(
        parent: String,
        child: String,
    ): String = normalize("${normalize(parent).trimEnd('/')}/$child")

    override fun absolutePath(path: String): String = normalize(path)

    override fun exists(path: String): Boolean {
        val normalized = normalize(path)
        return files.containsKey(normalized) || directories.contains(normalized)
    }

    override fun isDirectory(path: String): Boolean {
        return directories.contains(normalize(path))
    }

    override fun createDirectories(path: String) {
        directories += normalize(path)
    }

    override fun listFiles(path: String): List<String> {
        val directory = normalize(path).trimEnd('/')
        val result = mutableListOf<String>()
        result.addAll(files.keys.filter { parent(it) == directory }.sorted())
        result.addAll(directories.filter { parent(it) == directory }.sorted())
        return result
    }

    override fun readText(path: String): String =
        files[normalize(path)]?.decodeToString() ?: error("Missing file: $path")

    override fun readBytes(path: String): ByteArray =
        files[normalize(path)] ?: error("Missing file: $path")

    override fun writeText(path: String, text: String) {
        check(writeFailurePath?.let { path == it || path.startsWith("$it.") } != true) { "Cannot write $path" }
        val normalized = normalize(path)
        parent(normalized)?.let { directories += it }
        files[normalized] = text.encodeToByteArray()
    }

    override fun writeBytes(path: String, bytes: ByteArray) {
        val normalized = normalize(path)
        parent(normalized)?.let { directories += it }
        files[normalized] = bytes
    }

    override fun sink(path: String): okio.BufferedSink {
        val normalized = normalize(path)
        parent(normalized)?.let { directories += it }
        val buffer = okio.Buffer()
        return object : okio.Sink {
            override fun write(source: okio.Buffer, byteCount: Long) {
                buffer.write(source, byteCount)
            }

            override fun flush() {
                // Sink flush — no-op for in-memory buffer
            }

            override fun close() {
                files[normalized] = buffer.readByteArray()
            }

            override fun timeout() = okio.Timeout.NONE
        }.buffer()
    }

    override fun atomicReplace(source: String, target: String) {
        check(target != replaceFailurePath) { "Cannot replace $target" }
        files[normalize(target)] = files.remove(normalize(source)) ?: error("Missing file: $source")
    }

    override fun deleteFile(path: String) {
        files.remove(normalize(path))
    }

    private fun normalize(path: String): String {
        val parts = path.split("/")
            .filter { it.isNotBlank() && it != "." }
            .fold(mutableListOf<String>()) { accumulator, part ->
                if (part == "..") {
                    if (accumulator.isNotEmpty()) {
                        accumulator.removeAt(accumulator.lastIndex)
                    }
                } else {
                    accumulator += part
                }
                accumulator
            }
        return "/" + parts.joinToString("/")
    }
}

private class RecordingClientAnalytics : Analytics {
    val events = mutableListOf<AnalyticsEvent>()
    override fun track(event: AnalyticsEvent) { events += event }
    override suspend fun flush(timeoutMillis: Long): AnalyticsFlushResult = AnalyticsFlushResult.COMPLETED
    override fun close() = Unit
}

private const val JOB_STATUS_PATH = "/api/projects/project-a/documentation/ingestion-jobs/job-a"

private fun jobStatus(status: String, fields: String = ""): AuthenticatedHttpResult =
    AuthenticatedHttpResult.Success(
        """{"jobId":"job-a","status":"$status","currentStep":"$status","attempt":1,""" +
            (if (fields.isEmpty()) "" else "$fields,") + """"progress":{"completed":5,"total":5,"processedItems":0}}""",
    )

private const val PALETTE_CATALOG_PATH = "/api/projects/project-a/design-systems/catalog/palette"
private const val OKLCH_CATALOG_PATH = "$PALETTE_CATALOG_PATH?colorSpace=oklch"
private const val PREVIOUS_COLORS = "{ \"base\": { \"red\": { \"500\": \"#FF0000\" } } }\n"

/** Версия ссылки в запросах ДС; общий каталог палитры не версионируется. */
private fun Map<String, AuthenticatedHttpResult>.withVersionQuery(): Map<String, AuthenticatedHttpResult> =
    mapKeys { (path, _) -> if (path == PALETTE_CATALOG_PATH) path else "$path?version=1.0.0" }
