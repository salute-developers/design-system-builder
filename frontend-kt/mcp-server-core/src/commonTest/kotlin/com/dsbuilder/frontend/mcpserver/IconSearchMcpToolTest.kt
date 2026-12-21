package com.dsbuilder.frontend.mcpserver

import com.dsbuilder.frontend.core.application.ContextResolver
import com.dsbuilder.frontend.core.application.ProjectApiUrlProvider
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClient
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.feature.components.componentsApplicationModule
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IconSearchMcpToolTest {
    private var response: AuthenticatedHttpResult? = null
    private val paths = mutableListOf<String>()
    private val factory = object : AuthenticatedHttpClientFactory {
        override fun create(apiUrl: String, apiKey: String): AuthenticatedHttpClient = error("No key")
        override fun create(apiUrl: String, credential: BackendCredential): AuthenticatedHttpClient {
            assertEquals(BackendCredential.Anonymous, credential)
            assertEquals("https://fixture.example", apiUrl)
            return object : AuthenticatedHttpClient {
                override suspend fun post(path: String, body: String): AuthenticatedHttpResult = error("No writes")
                override suspend fun get(path: String): AuthenticatedHttpResult {
                    paths += path
                    return response ?: AuthenticatedHttpResult.Success(
                        """{"source":{"package":"icons","version":"1","loadedAt":"2026-01-01T00:00:00Z",
                            "loadId":"abcdef123456"},"assetsBaseUrl":"https://assets/",
                            "icons":[{"name":"CloseOutline","style":"outline",
                            "category":"Action","aliases":["закрыть"],
                            "legacyKey":"close.outline","sizes":[16,24]}]}""",
                    )
                }
            }
        }
    }

    private var invalidUrl = false
    private val graph = koinApplication {
        modules(
            componentsApplicationModule(),
            module {
                single { ContextResolver(emptyList()) }
                single<ProjectApiUrlProvider> {
                    ProjectApiUrlProvider {
                        require(!invalidUrl) { "secret" }
                        ProjectApiUrl(requireNotNull(it))
                    }
                }
                single<AuthenticatedHttpClientFactory> { factory }
            },
        )
    }
    private val server = DsBuilderMcpServerCore(
        McpServerConfig(apiUrlOverride = "https://fixture.example"),
        McpProjectStatusReader { _, _, _ -> error("No status") },
        searchIconsUseCase = graph.koin.get(),
    )

    private suspend fun call(input: String) = server.callTool("icons_search", Json.parseToJsonElement(input).jsonObject)

    @Test
    fun guestCanSearchByAliasAndLinkWithoutRememberingProject() = runTest {
        val result = call(
            """{"query":" Закрыть ","designSystem":"dsbuilder://projects/p/design-systems/ds",
                "size":24,"style":"outline","category":"Action"}""",
        )
        assertFalse(result.isError, result.body)
        assertContains(result.body, "close.outline.24")
        assertContains(result.body, "https://assets/24/CloseOutline.svg")
        assertFalse("close.outline.16" in result.body)
        assertContains(call("""{"query":"close"}""").body, "CONTEXT_REQUIRED")
        assertFalse(call("""{"query":"close","projectId":"a/b"}""").isError)
        assertEquals(listOf("p", "a%2Fb").map { "/api/projects/$it/design-systems/catalog/icons" }, paths)
    }

    @Test
    fun rejectsInvalidArgumentsBeforeHttp() = runTest {
        val invalid = listOf(
            "{}", """{"query":" "}""", """{"query":true}""", """{"query":"x","size":"24"}""",
            """{"query":"x","limit":51}""", """{"query":"x","limit":0}""", """{"query":"x","size":12}""",
            """{"query":"x","style":"other"}""", """{"query":"x","projectId":"p","designSystem":"d"}""",
            """{"query":"x","extra":false}""", """{"query":"x","category":null}""",
        )
        invalid.forEach { assertContains(call(it).body, "INVALID_ARGUMENT", message = it) }
        assertTrue(paths.isEmpty())
    }

    @Test
    fun rejectsInvalidApiUrlWithoutRequestOrLeakingDetails() = runTest {
        invalidUrl = true
        val result = call("""{"query":"close","projectId":"p"}""")
        assertTrue(result.isError)
        assertContains(result.body, "INVALID_CONTEXT")
        assertFalse("secret" in result.body)
        assertTrue(paths.isEmpty())
    }

    @Test
    fun rejectsInvalidOrCredentialedAssetLinks() = runTest {
        val invalid = listOf(
            "not a URL",
            "https://secret@assets",
            "https://assets?secret",
            "https://assets/#secret",
            "https://assets:abc",
            "https://:443",
        )
        for (base in invalid) {
            response = AuthenticatedHttpResult.Success(
                """{"source":{"package":"icons","version":"1","loadedAt":"2026-01-01T00:00:00Z",
                    "loadId":"abcdef123456"},"assetsBaseUrl":"$base","icons":[]}""",
            )
            val result = call("""{"projectId":"p","query":"x"}""")
            assertContains(result.body, "BACKEND_UNAVAILABLE")
            assertFalse(base in result.body)
        }
    }

    @Test
    fun distinguishesEmptyCatalogFromUnreadableOrForbiddenCatalog() = runTest {
        val args = """{"projectId":"p","query":"x"}"""
        response = AuthenticatedHttpResult.Success("""{"source":null,"assetsBaseUrl":null,"icons":[]}""")
        assertEquals("""{"total":0,"items":[]}""", call(args).body)
        response = AuthenticatedHttpResult.Success("""{"source":false,"assetsBaseUrl":null,"icons":[]}""")
        assertContains(call(args).body, "BACKEND_UNAVAILABLE")
        response = AuthenticatedHttpResult.Success("secret")
        assertContains(call(args).body, "BACKEND_UNAVAILABLE")
        response = AuthenticatedHttpResult.Failure("secret", 403)
        val result = call(args)
        assertTrue(result.isError)
        assertContains(result.body, "FORBIDDEN")
        assertFalse("secret" in result.body)
    }
}
