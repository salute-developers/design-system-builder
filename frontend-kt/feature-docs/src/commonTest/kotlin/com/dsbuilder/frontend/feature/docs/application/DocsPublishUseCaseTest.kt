package com.dsbuilder.frontend.feature.docs.application

import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.CredentialResult
import com.dsbuilder.frontend.core.application.ProjectApiUrlProvider
import com.dsbuilder.frontend.core.application.ProjectContextReadResult
import com.dsbuilder.frontend.core.application.ProjectContextReader
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.auth.BackendCredentialType
import com.dsbuilder.frontend.core.domain.CredentialEnvName
import com.dsbuilder.frontend.core.domain.CredentialPolicy
import com.dsbuilder.frontend.core.domain.DesignSystemId
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.core.domain.ProjectId
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DocsPublishUseCaseTest {
    @Test
    fun publishesWithSelectedBearerCredential() = runTest {
        var uploaded: DocsUploadRequest? = null
        val context = ProjectContext(
            ProjectId("project-a"),
            DesignSystemId("ds-a"),
            CredentialEnvName("PROJECT_KEY"),
            "/repo/.sdds/config.json",
            credentialPolicy = CredentialPolicy.USER_SESSION,
        )
        val useCase = DocsPublishUseCase(
            projectContextReader = ProjectContextReader { ProjectContextReadResult.Found(context) },
            credentialProvider = object : CredentialProvider {
                override suspend fun resolve(
                    apiUrl: ProjectApiUrl,
                    projectKeyOverride: String?,
                    credentialEnvName: CredentialEnvName,
                ): CredentialResult = error("Policy-aware resolution is required")

                override suspend fun resolve(
                    apiUrl: ProjectApiUrl,
                    projectKeyOverride: String?,
                    credentialEnvName: CredentialEnvName,
                    policy: CredentialPolicy,
                ): CredentialResult {
                    assertEquals(CredentialPolicy.USER_SESSION, policy)
                    return CredentialResult.Selected(
                        BackendCredential.Bearer("access"),
                        BackendCredentialType.USER_SESSION,
                    )
                }
            },
            projectApiUrlProvider = ProjectApiUrlProvider { ProjectApiUrl("https://api.example.com") },
            publisher = object : DocsHttpClient {
                override suspend fun uploadBundle(request: DocsUploadRequest): DocsUploadResult {
                    uploaded = request
                    return DocsUploadResult.Accepted("bundle-a", "job-a", "accepted")
                }
            },
            statusReader = { error("--no-wait must not read the job status") },
        )

        val result = useCase.execute(DocsPublishCommand("/tmp/bundle.tar.gz", null, null, waitForResult = false))

        assertIs<DocsPublishResult.Accepted>(result)
        assertEquals(BackendCredential.Bearer("access"), uploaded?.credential)
        assertEquals(ProjectId("project-a"), uploaded?.projectId)
    }

    @Test
    fun waitsForPublicationAndReportsOnlyWarnings() = runTest {
        val reads = ArrayDeque(
            listOf(
                status("accepted"),
                status("indexing"),
                status(
                    "published",
                    publicationId = "pub-1",
                    diagnostics = listOf(
                        DocsJobDiagnostic("warning", "MISSING_LOCAL_LINK", "Missing: cli.md", "content/quick_start.md"),
                    ),
                ),
            ),
        )
        val requests = mutableListOf<DocsJobStatusRequest>()
        val accepted = mutableListOf<Pair<String, String>>()

        val result = useCase { request ->
            requests += request
            reads.removeFirst()
        }
            .execute(DocsPublishCommand("/tmp/bundle.tar.gz", null, null)) { bundle, job -> accepted += bundle to job }

        val published = assertIs<DocsPublishResult.Published>(result)
        assertEquals("pub-1", published.publicationId)
        assertEquals(listOf("MISSING_LOCAL_LINK"), published.warnings.map { it.code })
        assertEquals(listOf("bundle-a" to "job-a"), accepted)
        assertEquals(3, requests.size)
        assertTrue(requests.all { it.jobId == "job-a" && it.projectId == ProjectId("project-a") })
    }

    @Test
    fun failedProcessingReturnsFailureAndBlockingDiagnostics() = runTest {
        val failed = status(
            "failed",
            failure = DocsJobFailure("DOCUMENTATION_VALIDATION_FAILED", "Documentation is invalid"),
            diagnostics = listOf(
                DocsJobDiagnostic("error", "MISSING_LOCAL_ASSET", "Missing image", "content/page.md"),
                DocsJobDiagnostic("warning", "PAGE_WITHOUT_SUBJECTS", "No subjects", "content/page.md"),
            ),
        )

        val result = useCase { failed }.execute(DocsPublishCommand("/tmp/bundle.tar.gz", null, null))

        val failure = assertIs<DocsPublishResult.ProcessingFailed>(result)
        assertEquals("DOCUMENTATION_VALIDATION_FAILED", failure.failure?.code)
        assertEquals(listOf("MISSING_LOCAL_ASSET"), failure.errors.map { it.code })
    }

    @Test
    fun timeoutReportsLastKnownStatus() = runTest {
        var reads = 0

        val result = useCase {
            reads++
            status("chunking")
        }
            .execute(DocsPublishCommand("/tmp/bundle.tar.gz", null, null, waitTimeoutSeconds = 10))

        val running = assertIs<DocsPublishResult.StillProcessing>(result)
        assertEquals("chunking", running.lastStatus)
        assertEquals(10, running.timeoutSeconds)
        assertTrue(reads in 5..6, "polls every 2 seconds, got $reads")
    }

    @Test
    fun statusDeniedBeforeFirstReadIsReportedAsUnavailable() = runTest {
        val result = useCase { DocsJobStatusRead.Unavailable(403) }
            .execute(DocsPublishCommand("/tmp/bundle.tar.gz", null, null))

        assertEquals(DocsPublishResult.StatusUnavailable("bundle-a", "job-a", 403), result)
    }

    @Test
    fun transientFailuresAreRetriedUntilTerminalStatus() = runTest {
        val reads = ArrayDeque(
            listOf(
                DocsJobStatusRead.TransientFailure,
                status("validating"),
                DocsJobStatusRead.Unavailable(null),
                DocsJobStatusRead.TransientFailure,
                status("published", publicationId = "pub-2"),
            ),
        )

        val result = useCase { reads.removeFirst() }.execute(DocsPublishCommand("/tmp/bundle.tar.gz", null, null))

        assertEquals("pub-2", assertIs<DocsPublishResult.Published>(result).publicationId)
        assertTrue(reads.isEmpty())
    }

    private fun status(
        value: String,
        publicationId: String? = null,
        failure: DocsJobFailure? = null,
        diagnostics: List<DocsJobDiagnostic> = emptyList(),
    ) = DocsJobStatusRead.Read(DocsJobStatus(value, publicationId, failure, diagnostics))

    private fun useCase(statusReader: DocsJobStatusReader): DocsPublishUseCase {
        val context = ProjectContext(
            ProjectId("project-a"),
            DesignSystemId("ds-a"),
            CredentialEnvName("PROJECT_KEY"),
            "/repo/.sdds/config.json",
        )
        return DocsPublishUseCase(
            projectContextReader = ProjectContextReader { ProjectContextReadResult.Found(context) },
            credentialProvider = object : CredentialProvider {
                override suspend fun resolve(
                    apiUrl: ProjectApiUrl,
                    projectKeyOverride: String?,
                    credentialEnvName: CredentialEnvName,
                ): CredentialResult = CredentialResult.Selected(
                    BackendCredential.Bearer("access"),
                    BackendCredentialType.USER_SESSION,
                )
            },
            projectApiUrlProvider = ProjectApiUrlProvider { ProjectApiUrl("https://api.example.com") },
            publisher = object : DocsHttpClient {
                override suspend fun uploadBundle(request: DocsUploadRequest): DocsUploadResult =
                    DocsUploadResult.Accepted("bundle-a", "job-a", "accepted")
            },
            statusReader = statusReader,
        )
    }
}
