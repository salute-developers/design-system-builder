package com.dsbuilder.frontend.feature.ds.data

import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.domain.CredentialEnvName
import com.dsbuilder.frontend.core.domain.DesignSystemId
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.core.domain.ProjectId
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClient
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.feature.ds.application.ModelReadCommand
import com.dsbuilder.frontend.feature.ds.application.ModelReadOperation
import com.dsbuilder.frontend.feature.ds.application.ModelReadResult
import com.dsbuilder.frontend.feature.ds.application.ModelReadRuntime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HttpModelReadRemoteSourceTest {
    @Test
    fun `journal tool reads the action endpoint and checks body metadata against headers`() = runTest {
        val action = """{"actionId":"g_$ID","grouped":true,"sources":["colors"]}"""
        val body = """{"items":[$action],"context":$DRAFT_CONTEXT,"snapshot":"draft-12","nextCursor":"next-page"}"""
        var path = ""
        val source = source {
            path = it
            success(body)
        }
        val command = ModelReadCommand(
            ModelReadOperation.CHANGES,
            version = "draft",
            filters = mapOf("source" to "colors"),
        )
        val page = assertIs<ModelReadResult.Success>(source.read(runtime(), command)).value.jsonObject
        assertTrue(path.contains("/changes/actions?"))
        assertTrue(path.contains("source=colors"))
        assertEquals(1, page.getValue("items").jsonArray.size)
        assertEquals("draft-12", page.getValue("snapshot").jsonPrimitive.content)
        assertEquals("next-page", page.getValue("nextCursor").jsonPrimitive.content)
        val invalid = source { success(body.replace("next-page", "another-page")) }
        assertEquals(
            "INVALID_BACKEND_RESPONSE",
            assertIs<ModelReadResult.Failed>(invalid.read(runtime(), command)).code,
        )
    }

    @Test
    fun `journal publication continuation keeps the actual boundary and guest denial has no data`() = runTest {
        val context = """{"designSystemId":"$ID","version":"1.2.3","versionId":"$ID"}"""
        val paths = mutableListOf<String>()
        val source = source { path ->
            paths += path
            success("""{"items":[],"context":$context,"snapshot":"published","nextCursor":null}""")
                .copy(headers = mapOf("x-ds-read-context" to context, "x-ds-page-limit" to "50"))
        }
        val command = ModelReadCommand(ModelReadOperation.CHANGES)
        val first = assertIs<ModelReadResult.Success>(source.read(runtime(), command)).value.jsonObject
        val actual = first.getValue("context").jsonObject
        source.read(
            runtime(),
            command.copy(
                version = actual.getValue("version").jsonPrimitive.content,
                filters = mapOf("versionId" to actual.getValue("versionId").jsonPrimitive.content),
                cursor = "previous-page",
            ),
        )
        assertEquals("1.2.3", actual.getValue("version").jsonPrimitive.content)
        assertTrue(paths.last().contains("versionId=$ID"))
        assertTrue(paths.last().contains("cursor=previous-page"))
        val guest = runtime().copy(credential = BackendCredential.Anonymous)
        val denial = source { AuthenticatedHttpResult.Failure("private journal", 403) }
            .read(guest, command)
        assertEquals("FORBIDDEN", assertIs<ModelReadResult.Failed>(denial).code)
    }

    @Test
    fun `a changed journal snapshot tells both launchers to restart pagination`() = runTest {
        val source = source { AuthenticatedHttpResult.Failure("conflict", 409) }
        val result = source.read(runtime(), ModelReadCommand(ModelReadOperation.CHANGES, version = "draft"))
        assertEquals("JOURNAL_SNAPSHOT_STALE", assertIs<ModelReadResult.Failed>(result).code)
    }

    @Test
    fun `shared model context keeps Core identity when the draft revision is unchanged`() = runTest {
        var version = "A"
        val source = source {
            val release = """{"releaseId":"$ID","libraryId":"uikit-compose","platform":"compose",
                "version":"$version","metaSha256":null,"provenance":"imported","secret":"excluded"}"""
            success("[]").copy(
                headers = mapOf(
                    "x-ds-read-context" to DRAFT_CONTEXT.dropLast(1) + ",\"coreReleases\":[$release]}",
                    "x-ds-page-limit" to "50",
                ),
            )
        }
        suspend fun read() = assertIs<ModelReadResult.Success>(
            source.read(runtime(), ModelReadCommand(ModelReadOperation.COMPONENTS, version = "draft")),
        ).value.jsonObject.getValue("context").jsonObject
        val a = read()
        version = "B"
        val b = read()
        assertEquals(a["draftRevision"], b["draftRevision"])
        assertEquals(
            "A",
            a.getValue("coreReleases").jsonArray.single().jsonObject.getValue("version").jsonPrimitive.content,
        )
        assertEquals(
            "B",
            b.getValue("coreReleases").jsonArray.single().jsonObject.getValue("version").jsonPrimitive.content,
        )
        assertFalse("secret" in b.getValue("coreReleases").jsonArray.single().jsonObject)
    }

    @Test
    fun `filters and page size are sent to server without local truncation or name matching`() = runTest {
        var requested = ""
        val source = source { path ->
            requested = path
            success("""[{"id":"one","name":"server-result"}]""")
        }
        val result = source.read(
            runtime(),
            ModelReadCommand(
                ModelReadOperation.TOKENS,
                version = "draft",
                filters = mapOf("name" to "a b", "type" to "color"),
            ),
        )
        val value = assertIs<ModelReadResult.Success>(result).value.jsonObject
        assertTrue(requested.contains("name=a%20b"))
        assertTrue(requested.contains("type=color"))
        assertTrue(requested.contains("limit=50"))
        assertEquals(
            "server-result",
            value.getValue("items").jsonArray.single().jsonObject["name"]?.jsonPrimitive?.content,
        )
        assertEquals("next-page", value["nextCursor"]?.jsonPrimitive?.content)
    }

    @Test
    fun `model summaries retain every server item and only remove verbose fields`() = runTest {
        for (operation in listOf(ModelReadOperation.TOKENS, ModelReadOperation.COMPONENTS)) {
            val result = source {
                success(
                    """[
                      {"id":"one","name":"server-a","type":"color","platform":"web","createdAt":"now"},
                      {"id":"two","name":"server-b","type":"color","platform":"web","createdAt":"now"}
                    ]""",
                )
            }.read(runtime(), ModelReadCommand(operation, version = "draft", filters = mapOf("name" to "requested")))
            val items = assertIs<ModelReadResult.Success>(result).value.jsonObject.getValue("items").jsonArray
            assertEquals(listOf("one", "two"), items.map { it.jsonObject.getValue("id").jsonPrimitive.content })
            assertTrue(items.all { "createdAt" !in it.jsonObject })
            val expected = if (operation == ModelReadOperation.TOKENS) "type" else "platform"
            assertTrue(items.all { expected in it.jsonObject })
        }
    }

    @Test
    fun `token detail and values forward version and exact value selectors to ID routes`() = runTest {
        val paths = mutableListOf<String>()
        val source = source { path ->
            paths += path
            AuthenticatedHttpResult.Success("{}", mapOf("x-ds-read-context" to DRAFT_CONTEXT))
        }
        val filters = mapOf("tenantId" to ID, "mode" to "dark", "platform" to "android")
        for (operation in listOf(ModelReadOperation.TOKEN, ModelReadOperation.TOKEN_VALUES)) {
            val command = ModelReadCommand(
                operation,
                ID,
                "draft",
                if (operation == ModelReadOperation.TOKEN_VALUES) filters else emptyMap(),
            )
            assertIs<ModelReadResult.Success>(source.read(runtime(), command))
        }
        assertTrue(paths.first().endsWith("/tokens/$ID?version=draft"))
        val values = paths.last()
        assertTrue(values.contains("/tokens/$ID/values?"))
        for ((key, value) in filters + ("version" to "draft")) assertTrue(values.contains("$key=$value"))
    }

    @Test
    fun `missing or invalid metadata fails instead of reporting end of list`() = runTest {
        val bad = listOf(
            AuthenticatedHttpResult.Success("[]"),
            success("[]").copy(readHeadersValid = false),
            success("[]").copy(headers = mapOf("x-ds-read-context" to DRAFT_CONTEXT)),
            success("[]").copy(headers = mapOf("x-ds-page-limit" to "50")),
            success("[]").copy(headers = mapOf("x-ds-read-context" to "{}", "x-ds-page-limit" to "50")),
            success("[]").copy(headers = mapOf("x-ds-read-context" to DRAFT_CONTEXT, "x-ds-page-limit" to "0")),
            success("[]").copy(headers = mapOf("x-ds-read-context" to DRAFT_CONTEXT, "x-ds-page-limit" to "50.0")),
        )
        bad.forEach { response ->
            val result = source { response }.read(
                runtime(),
                ModelReadCommand(ModelReadOperation.TOKENS, version = "draft"),
            )
            assertEquals("INVALID_BACKEND_RESPONSE", assertIs<ModelReadResult.Failed>(result).code)
        }
    }

    @Test
    fun `final page has no cursor and unknown context fields never leak`() = runTest {
        val context = DRAFT_CONTEXT.dropLast(1) + ",\"Authorization\":\"secret\",\"internalUrl\":\"private\"}"
        val response = AuthenticatedHttpResult.Success(
            "[]",
            mapOf(
                "x-ds-read-context" to context,
                "x-ds-page-limit" to "50",
            ),
        )
        val result = source { response }.read(
            runtime(),
            ModelReadCommand(ModelReadOperation.TENANTS, version = "draft"),
        )
        val value = assertIs<ModelReadResult.Success>(result).value.jsonObject
        assertFalse("nextCursor" in value)
        assertFalse(value.toString().contains("secret"))
        assertFalse(value.toString().contains("private"))
    }

    @Test
    fun `HTTP failures preserve categories without exposing raw backend body`() = runTest {
        mapOf(
            400 to "INVALID_QUERY",
            401 to "PAT_INVALID",
            403 to "FORBIDDEN",
            404 to "NOT_FOUND",
            503 to "BACKEND_UNAVAILABLE",
        )
            .forEach { (status, code) ->
                val result = source { AuthenticatedHttpResult.Failure("secret-value", status) }
                    .read(runtime(), ModelReadCommand(ModelReadOperation.TOKEN, ID, "draft"))
                val failure = assertIs<ModelReadResult.Failed>(result)
                assertEquals(code, failure.code)
                assertFalse(failure.message.contains("secret-value"))
                if (status == 401) assertTrue(failure.message.contains("PAT"))
            }
    }

    @Test
    fun `appearance ID is used directly and component metadata uses the selected system version`() = runTest {
        val paths = mutableListOf<String>()
        val source = source { path ->
            paths += path
            if (path.contains("appearances/")) {
                AuthenticatedHttpResult.Success("[]", mapOf("x-ds-read-context" to DRAFT_CONTEXT))
            } else {
                AuthenticatedHttpResult.Success(
                    "{\"id\":\"$ID\"}",
                    mapOf("x-ds-read-context" to """{"designSystemId":"$ID","version":"1.2.3","versionId":"$ID"}"""),
                )
            }
        }
        assertIs<ModelReadResult.Success>(
            source.read(
                runtime(),
                ModelReadCommand(
                    ModelReadOperation.APPEARANCE_VARIATIONS,
                    ID,
                    "draft",
                ),
            ),
        )
        assertIs<ModelReadResult.Success>(
            source.read(
                runtime(),
                ModelReadCommand(
                    ModelReadOperation.COMPONENT,
                    ID,
                    "1.2.3",
                ),
            ),
        )
        assertTrue(paths.first().contains("/appearances/$ID/variations?version=draft"))
        assertTrue(paths.last().endsWith("/components/$ID?version=1.2.3"))
    }

    private fun runtime() = ModelReadRuntime(
        ProjectContext(ProjectId("project"), DesignSystemId(ID), CredentialEnvName("KEY"), ""),
        "https://public.example.test",
        BackendCredential.PersonalAccessToken("test-key"),
    )

    private fun source(response: (String) -> AuthenticatedHttpResult) = HttpModelReadRemoteSource(
        object : AuthenticatedHttpClientFactory {
            override fun create(apiUrl: String, credential: BackendCredential): AuthenticatedHttpClient =
                create(apiUrl, "test-key")

            override fun create(
                apiUrl: String,
                apiKey: String,
            ): AuthenticatedHttpClient = object : AuthenticatedHttpClient {
                override suspend fun get(path: String): AuthenticatedHttpResult = response(path)
                override suspend fun post(
                    path: String,
                    body: String,
                ): AuthenticatedHttpResult = error("Unexpected POST")
            }
        },
    )

    private fun success(body: String) = AuthenticatedHttpResult.Success(
        body,
        mapOf(
            "x-ds-read-context" to DRAFT_CONTEXT,
            "x-ds-page-limit" to "50",
            "x-ds-next-cursor" to "next-page",
        ),
    )

    private companion object {
        const val ID = "550e8400-e29b-41d4-a716-446655440000"
        val DRAFT_CONTEXT = """
            {
              "designSystemId": "550e8400-e29b-41d4-a716-446655440000",
              "version": "draft",
              "draftId": "550e8400-e29b-41d4-a716-446655440001",
              "draftRevision": 12
            }
        """.trimIndent()
    }
}
