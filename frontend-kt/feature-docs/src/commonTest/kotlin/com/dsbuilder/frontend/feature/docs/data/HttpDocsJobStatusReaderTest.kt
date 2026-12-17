package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectId
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClient
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.feature.docs.application.DocsJobDiagnostic
import com.dsbuilder.frontend.feature.docs.application.DocsJobFailure
import com.dsbuilder.frontend.feature.docs.application.DocsJobStatusRead
import com.dsbuilder.frontend.feature.docs.application.DocsJobStatusRequest
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class HttpDocsJobStatusReaderTest {
    private val request = DocsJobStatusRequest(
        ProjectApiUrl("https://api.example.com"),
        BackendCredential.PersonalAccessToken("key"),
        ProjectId("project-a"),
        "job-a",
    )

    @Test
    fun `status is read from the project scoped endpoint ignoring unknown fields`() = runTest {
        val paths = mutableListOf<String>()
        val body = """
            {"jobId":"job-a","status":"failed","currentStep":"failed","attempt":1,
             "progress":{"completed":1,"total":5,"processedItems":0},"futureField":true,
             "failure":{"code":"INVALID_STRUCTURED_ARTIFACT","message":"Invalid","retryable":false},
             "diagnostics":[{"level":"error","code":"INVALID_STRUCTURED_ARTIFACT","message":"Invalid",
               "path":null,"artifactType":"COMPONENTS_INFO","subject":null}]}
        """.trimIndent()

        val read = reader(paths) { AuthenticatedHttpResult.Success(body) }.read(request)

        assertEquals(listOf("/api/projects/project-a/documentation/ingestion-jobs/job-a"), paths)
        val status = assertIs<DocsJobStatusRead.Read>(read).status
        assertEquals("failed", status.status)
        assertEquals(DocsJobFailure("INVALID_STRUCTURED_ARTIFACT", "Invalid"), status.failure)
        assertEquals(
            listOf(DocsJobDiagnostic("error", "INVALID_STRUCTURED_ARTIFACT", "Invalid", null)),
            status.diagnostics,
        )
    }

    @Test
    fun `denied and unreachable status is unavailable while throttling and server errors are transient`() = runTest {
        listOf(401, 403, 404, null).forEach { code ->
            val read = reader { AuthenticatedHttpResult.Failure("denied", code) }.read(request)
            assertEquals(DocsJobStatusRead.Unavailable(code), read)
        }
        listOf(429, 500, 503).forEach { code ->
            val read = reader { AuthenticatedHttpResult.Failure("busy", code) }.read(request)
            assertEquals(DocsJobStatusRead.TransientFailure, read)
        }
        assertEquals(
            DocsJobStatusRead.TransientFailure,
            reader { AuthenticatedHttpResult.Success("<html>gateway</html>") }.read(request),
        )
    }

    private fun reader(
        paths: MutableList<String> = mutableListOf(),
        response: () -> AuthenticatedHttpResult,
    ) = HttpDocsJobStatusReader(
        object : AuthenticatedHttpClientFactory {
            override fun create(apiUrl: String, apiKey: String): AuthenticatedHttpClient =
                object : AuthenticatedHttpClient {
                    override suspend fun get(path: String): AuthenticatedHttpResult {
                        paths += path
                        return response()
                    }

                    override suspend fun post(path: String, body: String): AuthenticatedHttpResult =
                        error("Unexpected POST")
                }
        },
    )
}
