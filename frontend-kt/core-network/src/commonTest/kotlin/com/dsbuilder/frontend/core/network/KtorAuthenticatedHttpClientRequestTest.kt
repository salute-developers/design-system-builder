package com.dsbuilder.frontend.core.network

import com.dsbuilder.frontend.core.auth.BackendCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Перенесено из `cli/DsBuilderCliTest.kt` при выносе `core.http` в отдельный Gradle-модуль
 * `core-network` (ADR-0004).
 */
class KtorAuthenticatedHttpClientRequestTest {
    private class FetchTransportFailure : Throwable("Fail to fetch")

    @Test
    fun transportThrowableBecomesFailureWithoutHttpStatus() = runTest {
        val engine = MockEngine { throw FetchTransportFailure() }
        HttpClient(engine).use { http ->
            val client = KtorAuthenticatedHttpClientFactory { http }.create(
                "https://api.example.test",
                BackendCredential.Anonymous,
            )
            val result = client.get("/selected-system") as AuthenticatedHttpResult.Failure
            assertEquals(null, result.statusCode)
            assertTrue(result.message.contains("Backend is unreachable"))
        }
    }

    @Test
    fun notFoundKeepsTheExplicitMachineCodeWithoutExposingTheResponseBody() = runTest {
        val engine = MockEngine { request ->
            val body = if (request.url.encodedPath.endsWith("/missing-document")) {
                """{"code":"DOCUMENT_NOT_FOUND","message":"private body"}"""
            } else {
                """{"error":"not_found","message":"private body"}"""
            }
            respond(
                body,
                HttpStatusCode.NotFound,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        HttpClient(engine).use { http ->
            val client = KtorAuthenticatedHttpClientFactory { http }.create("https://api.example.test", "key")
            val document = client.get("/missing-document") as AuthenticatedHttpResult.Failure
            val resource = client.get("/missing-resource") as AuthenticatedHttpResult.Failure
            assertEquals("DOCUMENT_NOT_FOUND", document.code)
            assertEquals(null, resource.code)
            assertEquals(404, document.statusCode)
            assertFalse(document.message.contains("private body"))
        }
    }

    @Test
    fun anonymousReadsNeverSendAuthorization() = runTest {
        var calls = 0
        val engine = MockEngine { request ->
            assertEquals(null, request.headers[HttpHeaders.Authorization])
            calls++
            respond(content = "{}", status = HttpStatusCode.OK)
        }
        HttpClient(engine).use { http ->
            val client = KtorAuthenticatedHttpClientFactory { http }.create(
                "https://api.example.test",
                BackendCredential.Anonymous,
            )
            client.get("/selected-system")
            client.post("/selected-system/component-config/export", "{}")
        }
        assertEquals(2, calls)
    }

    @Test
    fun onlyUnambiguousReadHeadersCrossTheTransportBoundary() = runTest {
        val engine = MockEngine {
            respond(
                "[]",
                headers = headersOf(
                    "X-DS-Read-Context" to listOf("{}"),
                    "X-DS-Page-Limit" to listOf("50"),
                    "X-DS-Next-Cursor" to listOf("one", "two"),
                    "Authorization" to listOf("secret"),
                    "Set-Cookie" to listOf("session=secret"),
                    "X-Internal-Url" to listOf("private"),
                ),
            )
        }
        HttpClient(engine).use { http ->
            val client = KtorAuthenticatedHttpClientFactory { http }.create("https://api.example.test", "key")
            val result = client.get("/list") as AuthenticatedHttpResult.Success
            assertEquals(mapOf("x-ds-read-context" to "{}", "x-ds-page-limit" to "50"), result.headers)
            assertFalse(result.readHeadersValid)
        }
    }

    @Test
    fun ktorHttpClientSendsBearerMultipartWithoutProjectKey() = runTest {
        var request: HttpRequestData? = null
        val engine = MockEngine {
            request = it
            respond(content = "{}", status = HttpStatusCode.Forbidden)
        }
        val client = KtorAuthenticatedHttpClientFactory { HttpClient(engine) }.create(
            "https://api.example.com",
            BackendCredential.Bearer("user-access-token"),
        )

        val response = client.postMultipart(
            "/api/projects/project-a/documentation/bundles",
            MultipartFile("bundle", "docs-bundle.tar.gz", "application/gzip", byteArrayOf(1)),
        )

        assertEquals(403, response.statusCode)
        assertEquals("Bearer user-access-token", request!!.headers[HttpHeaders.Authorization])
    }

    @Test
    fun ktorHttpClientSendsProjectKeyAuthorizationAndMapsErrors() = runTest {
        var request: HttpRequestData? = null
        val engine = MockEngine {
            request = it
            respond(content = "{}", status = HttpStatusCode.Unauthorized)
        }
        val client = KtorAuthenticatedHttpClientFactory { HttpClient(engine) }.create(
            apiUrl = "https://api.example.com",
            apiKey = "secret-value",
        )

        val result = client.get("/api/projects/project-a")

        assertEquals(
            AuthenticatedHttpResult.Failure("Status: unauthorized. Credential is missing or invalid.", 401),
            result,
        )
        assertEquals("/api/projects/project-a", request!!.url.encodedPath)
        assertEquals("Bearer secret-value", request!!.headers[HttpHeaders.Authorization])
    }

    @Test
    fun ktorHttpClientSendsAuthenticatedMultipartRequest() = runTest {
        var request: HttpRequestData? = null
        val engine = MockEngine {
            request = it
            respond(content = """{"bundleId":"bundle-a","jobId":"job-a","status":"accepted"}""")
        }
        val client = KtorAuthenticatedHttpClientFactory { HttpClient(engine) }.create(
            apiUrl = "https://api.example.com/",
            apiKey = "secret-value",
        )

        val response = client.postMultipart(
            "/api/projects/project-a/documentation/bundles",
            MultipartFile("bundle", "docs-bundle.tar.gz", "application/gzip", byteArrayOf(1, 2, 3)),
        )

        assertEquals(200, response.statusCode)
        assertEquals("/api/projects/project-a/documentation/bundles", request!!.url.encodedPath)
        assertEquals("Bearer secret-value", request!!.headers[HttpHeaders.Authorization])
        assertTrue(request!!.body.contentType?.toString()?.startsWith("multipart/form-data") == true)
    }

    @Test
    fun ktorHttpClientSendsSeveralPartsWithAServiceTokenAndKeepsTheQuery() = runTest {
        var request: HttpRequestData? = null
        val engine = MockEngine {
            request = it
            respond(content = "{}", status = HttpStatusCode.OK)
        }
        val client = KtorAuthenticatedHttpClientFactory { HttpClient(engine) }.create(
            "https://api.example.com",
            BackendCredential.ServiceToken("service-token"),
        )

        val response = client.postMultipart(
            "/api/admin/compose-preview/plugin-builds?dryRun=true",
            listOf(
                MultipartFile("plugin", "plugin.zip", "application/zip", byteArrayOf(1, 2)),
                MultipartFile("meta", "meta.json", "application/json", "{}".encodeToByteArray()),
            ),
        )

        assertEquals(200, response.statusCode)
        assertEquals("Bearer service-token", request!!.headers[HttpHeaders.Authorization])
        assertEquals("/api/admin/compose-preview/plugin-builds", request!!.url.encodedPath)
        assertEquals("true", request!!.url.parameters["dryRun"])
        assertTrue(request!!.body.contentType?.match(ContentType.MultiPart.FormData) == true)
    }
}
