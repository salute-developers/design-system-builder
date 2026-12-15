package com.dsbuilder.frontend.feature.docs.application

import com.dsbuilder.frontend.core.application.ContextResolver
import com.dsbuilder.frontend.core.application.ContextSource
import com.dsbuilder.frontend.core.application.ContextSourceResult
import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.CredentialResult
import com.dsbuilder.frontend.core.application.RuntimeRequestResolver
import com.dsbuilder.frontend.core.application.RuntimeResolution
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.auth.BackendCredentialType
import com.dsbuilder.frontend.core.auth.EnvironmentReader
import com.dsbuilder.frontend.core.domain.CredentialEnvName
import com.dsbuilder.frontend.core.domain.DesignSystemId
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.core.domain.ProjectId
import com.dsbuilder.frontend.core.network.ApiUrlResolver
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClient
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.core.network.HttpMutationRequest
import com.dsbuilder.frontend.core.network.HttpMutationResult
import com.dsbuilder.frontend.core.network.MutationHttpMethod
import com.dsbuilder.frontend.feature.docs.data.HttpDesignDocumentRemoteSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Проверки адресного исходника без темы, платформы и скрытых повторов. */
class DesignDocumentUseCasesTest {
    @Test
    fun publishedContextCannotBeMutatedWithoutAnExplicitDraftSelection() = runTest {
        var calls = 0
        val feature = feature(
            "1.0.0",
            DesignDocumentRemoteSource { _, _ ->
                calls++
                DesignDocumentResult.Success("{}")
            },
        )
        val denied = feature.execute(DesignDocumentCommand.Update("text", "token", "key"))
        assertEquals("READ_ONLY_VERSION", assertIs<DesignDocumentResult.Failed>(denied).code)
        feature.execute(DesignDocumentCommand.Read())
        feature.execute(DesignDocumentCommand.Update("text", "token", "key", "draft"))
        assertEquals(2, calls)
    }

    @Test
    fun malformedCommandsFailBeforeResolvingOrCallingTheRemote() = runTest {
        val feature = feature("draft", DesignDocumentRemoteSource { _, _ -> error("must not call") })
        val commands = listOf(
            DesignDocumentCommand.Create("not-a-uuid", "key"),
            DesignDocumentCommand.Update("text", "", "key"),
            DesignDocumentCommand.Update("text", "token", ""),
            DesignDocumentCommand.Read("1.0.0", "id"),
        )
        commands.forEach {
            assertEquals("VALIDATION_FAILED", assertIs<DesignDocumentResult.Failed>(feature.execute(it)).code)
        }
    }

    @Test
    fun readSelectsThePublicationWithoutRequiringAPlatform() = runTest {
        val client = DocumentHttpClient()
        val remote = HttpDesignDocumentRemoteSource(DocumentHttpFactory(client))
        assertIs<DesignDocumentResult.Success>(remote.execute(runtime("1.0.0"), DesignDocumentCommand.Read()))
        assertEquals("/api/projects/project/design-systems/system/documents/design?version=1.0.0", client.path)
        remote.execute(runtime("1.0.0"), DesignDocumentCommand.Read(versionId = "specific"))
        assertTrue(client.path.endsWith("?versionId=specific"))
    }

    @Test
    fun updatePreservesTheExactSourceTokenAndKey() = runTest {
        val client = DocumentHttpClient()
        val remote = HttpDesignDocumentRemoteSource(DocumentHttpFactory(client))
        remote.execute(runtime(), DesignDocumentCommand.Update("| A | B |\n", "opaque-token", "stable-key"))
        val request = requireNotNull(client.mutation)
        assertEquals(MutationHttpMethod.PUT, request.method)
        assertEquals("stable-key", request.idempotencyKey)
        assertEquals("""{"content":"| A | B |\n","editToken":"opaque-token"}""", request.body)
    }

    @Test
    fun conflictsAndUnknownOutcomesAreNotRetried() = runTest {
        val client = DocumentHttpClient()
        val remote = HttpDesignDocumentRemoteSource(DocumentHttpFactory(client))
        client.result = HttpMutationResult.Response(409, """{"code":"DRAFT_STALE","draftId":"new"}""", emptyMap(), true)
        val conflict = remote.execute(runtime(), DesignDocumentCommand.Update("x", "old", "key"))
        assertEquals("DRAFT_STALE", assertIs<DesignDocumentResult.Failed>(conflict).code)
        assertEquals("new", conflict.details["draftId"])
        assertEquals(1, client.writes)
        client.result = HttpMutationResult.OutcomeUnknown("same-key")
        val unknown = remote.execute(runtime(), DesignDocumentCommand.Update("x", "old", "same-key"))
        assertEquals("OUTCOME_UNKNOWN", assertIs<DesignDocumentResult.Failed>(unknown).code)
        assertEquals("same-key", unknown.details["idempotencyKey"])
        assertEquals(2, client.writes)
    }

    @Test
    fun notFoundAndReadDenialHaveStableCodes() = runTest {
        val client = DocumentHttpClient()
        val remote = HttpDesignDocumentRemoteSource(DocumentHttpFactory(client))
        for ((status, code) in listOf(404 to "DOCUMENT_NOT_FOUND", 403 to "FORBIDDEN")) {
            client.read = AuthenticatedHttpResult.Failure(
                "denied", status, if (status == 404) "DOCUMENT_NOT_FOUND" else null,
            )
            val result = remote.execute(runtime(), DesignDocumentCommand.Read())
            assertEquals(code, assertIs<DesignDocumentResult.Failed>(result).code)
        }
    }

    @Test
    fun unresolvedVersionIsNotReportedAsAMissingDocument() = runTest {
        val client = DocumentHttpClient()
        client.read = AuthenticatedHttpResult.Failure("not found", 404)
        val remote = HttpDesignDocumentRemoteSource(DocumentHttpFactory(client))
        val result = remote.execute(runtime(), DesignDocumentCommand.Read(version = "99.0.0"))
        assertEquals("NOT_FOUND", assertIs<DesignDocumentResult.Failed>(result).code)
    }

    private fun feature(
        version: String,
        remote: DesignDocumentRemoteSource,
    ): DesignDocumentUseCases = DesignDocumentUseCases(
        RuntimeRequestResolver(
            ContextResolver(listOf(ContextSource { ContextSourceResult.Found(context(version)) })),
            ApiUrlResolver(EnvironmentReader { null }),
            object : CredentialProvider {
                override suspend fun resolve(
                    apiUrl: ProjectApiUrl,
                    projectKeyOverride: String?,
                    credentialEnvName: CredentialEnvName,
                ) = CredentialResult.Selected(
                    BackendCredential.PersonalAccessToken("test-key"),
                    BackendCredentialType.PERSONAL_ACCESS_TOKEN,
                )
            },
        ),
        remote,
    )
}

private fun context(version: String = "draft") = ProjectContext(
    ProjectId("project"),
    DesignSystemId("system"),
    CredentialEnvName("PROJECT_KEY"),
    "/workspace/.sdds/config.json",
    selectedVersion = version,
)
private fun runtime(version: String = "draft") = RuntimeResolution.Resolved(
    context(version),
    ProjectApiUrl("https://example.test"),
    BackendCredential.PersonalAccessToken("test-key"),
)
private const val DOCUMENT = """
{"documentId":"doc","name":"design.md","content":"text","versionId":"draft", "readOnly":false,
"editToken":"token","updatedAt":"now","updatedBy":"author"}
"""

private class DocumentHttpFactory(private val client: DocumentHttpClient) : AuthenticatedHttpClientFactory {
    override fun create(apiUrl: String, apiKey: String): AuthenticatedHttpClient = client
}
private class DocumentHttpClient : AuthenticatedHttpClient {
    var path = ""
    var mutation: HttpMutationRequest? = null
    var writes = 0
    var read: AuthenticatedHttpResult = AuthenticatedHttpResult.Success(DOCUMENT)
    var result: HttpMutationResult = HttpMutationResult.Response(200, DOCUMENT, emptyMap(), true)
    override suspend fun get(path: String): AuthenticatedHttpResult {
        this.path = path
        return read
    }
    override suspend fun post(path: String, body: String): AuthenticatedHttpResult = error("must not use unsafe POST")
    override suspend fun mutate(request: HttpMutationRequest): HttpMutationResult {
        mutation = request
        writes++
        return result
    }
}
