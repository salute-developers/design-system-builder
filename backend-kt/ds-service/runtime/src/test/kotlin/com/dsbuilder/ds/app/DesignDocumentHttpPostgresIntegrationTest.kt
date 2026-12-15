package com.dsbuilder.ds.app

import com.dsbuilder.ds.designsystems.domain.DesignDocumentEditToken
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.runTestApplication
import io.ktor.test.dispatcher.runTestWithRealTime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Настоящие PostgreSQL-транзакции документа: инициализация, CAS, повтор и публикация. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class DesignDocumentHttpPostgresIntegrationTest {
    @Test
    fun `new system contains baseline template and racing writes never overwrite a stale copy`() = withService {
        val system = client.api("POST", "/api/design-systems", body("name" to "R&amp;D", "projectName" to "docs")).obj()
        val path = "/api/design-systems/${system.field("id")}/documents/design"
        val initial = client.api("GET", path).obj()
        assertEquals("# R\\&amp\\;D", initial.field("content").lineSequence().first())
        assertTrue(initial.field("content").contains("## Принципы"))
        val noOp = client.api(
            "PUT",
            path,
            body("content" to initial.field("content"), "editToken" to initial.field("editToken")),
            actor = "another-reader",
        ).obj()
        assertEquals(initial.field("updatedAt"), noOp.field("updatedAt"))
        assertEquals(initial.field("updatedBy"), noOp.field("updatedBy"))
        val afterNoOp = client.api("GET", path).obj()
        assertEquals(initial.field("updatedAt"), afterNoOp.field("updatedAt"))
        assertEquals(initial.field("updatedBy"), afterNoOp.field("updatedBy"))
        val responses = coroutineScope {
            listOf("First\n\n| A | B |\n", "Second").map { content ->
                async { client.api("PUT", path, body("content" to content, "editToken" to initial.field("editToken"))) }
            }.awaitAll()
        }
        assertEquals(listOf(200, 409), responses.map { it.status.value }.sorted())
        assertEquals("DOCUMENT_EDIT_CONFLICT", responses.single { it.status.value == 409 }.obj().field("code"))
        val confirmed = responses.single { it.status.value == 200 }.obj()
        assertEquals(confirmed.field("content"), client.api("GET", path).obj().field("content"))
        val repeatedBody = body("content" to "Repeated  \r\n\r\n", "editToken" to confirmed.field("editToken"))
        val saved = client.api("PUT", path, repeatedBody, key = "save-repeat")
        assertEquals(HttpStatusCode.OK, saved.status, saved.bodyAsText())
        assertEquals("Repeated  \n\n", saved.obj().field("content"))
        val replay = client.api("PUT", path, repeatedBody, key = "save-repeat")
        assertEquals(saved.bodyAsText(), replay.bodyAsText())
    }

    @Test
    fun `publication freezes documents and rejects stale commands`() = withService { postgres ->
        val system = client.api(
            "POST",
            "/api/design-systems",
            body("name" to "Versioned docs", "projectName" to "docs"),
        ).obj()
        val root = "/api/design-systems/${system.field("id")}"
        val path = "$root/documents/design"
        val initial = client.api("GET", path).obj()
        val creationBody = body("expectedDraftId" to initial.field("versionId"))
        val existing = client.api("POST", path, creationBody, key = "existing")
        assertEquals(HttpStatusCode.OK, existing.status, existing.bodyAsText())
        val saved = client.api(
            "PUT",
            path,
            body("content" to "Published", "editToken" to initial.field("editToken")),
        ).obj()
        importFixtureCore(postgres)
        val cursor = client.api("GET", root).obj()
        val publication = client.api(
            "POST",
            "$root/versions",
            """{"draftId":"${cursor.field(
                "draftId",
            )}","draftRevision":${cursor.field("draftRevision")},"version":"1.0.0"}""",
        )
        assertEquals(HttpStatusCode.Created, publication.status, publication.bodyAsText())
        val historical = client.api("GET", "$path?versionId=${initial.field("versionId")}").obj()
        assertEquals("Published", historical.field("content"))
        assertEquals("true", historical.field("readOnly"))
        val staleSave = client.api("PUT", path, body("content" to "Late", "editToken" to saved.field("editToken")))
        assertEquals("DRAFT_STALE", staleSave.obj().field("code"))
        val staleCreate = client.api("POST", path, creationBody)
        assertEquals("DRAFT_STALE", staleCreate.obj().field("code"))
        val replay = client.api("POST", path, creationBody, key = "existing")
        assertEquals(existing.bodyAsText(), replay.bodyAsText())
        assertEquals("Published", client.api("GET", path).obj().field("content"))
    }

    @Test
    fun `write-only credentials cannot use creation or replay to read text`() = withService {
        val system = client.api(
            "POST",
            "/api/design-systems",
            body("name" to "Private docs", "projectName" to "docs"),
        ).obj()
        val path = "/api/design-systems/${system.field("id")}/documents/design"
        val document = client.api("GET", path).obj()
        val command = body("expectedDraftId" to document.field("versionId"))
        assertEquals(HttpStatusCode.OK, client.api("POST", path, command, key = "protected").status)
        val forbidden = client.api("POST", path, command, key = "protected", writeOnly = true)
        assertEquals(HttpStatusCode.Forbidden, forbidden.status, forbidden.bodyAsText())
        val fresh = client.api("POST", path, command, writeOnly = true)
        assertEquals(HttpStatusCode.Forbidden, fresh.status)
        assertTrue(!forbidden.bodyAsText().contains("Принципы"))
    }

    @Test
    fun `legacy system creates one document and reverting creation allows a new identity`() = withService { postgres ->
        val (system, draft) = legacySystem(postgres)
        val root = "/api/design-systems/$system"
        val path = "$root/documents/design"
        assertEquals(HttpStatusCode.NotFound, client.api("GET", path).status)
        val command = body("expectedDraftId" to draft.toString())
        val responses = coroutineScope { List(2) { async { client.api("POST", path, command) } }.awaitAll() }
        assertEquals(listOf(200, 201), responses.map { it.status.value }.sorted())
        val initial = responses.single { it.status.value == 201 }.obj()
        val page = client.api("GET", "$root/changes/actions?source=documentation").obj()
        val action = page.getValue("items").jsonArray.single().jsonObject
        assertEquals("design-document", action.field("entityType"))
        val summary = page.getValue("summary").jsonObject
        assertEquals("1", summary.getValue("sources").jsonObject.field("documentation"))
        assertEquals("0", summary.getValue("sources").jsonObject.field("components"))
        val snapshot = java.net.URLEncoder.encode(page.field("snapshot"), "UTF-8")
        val details = client.api(
            "GET",
            "$root/changes/actions/${action.field("actionId")}?snapshot=$snapshot",
        ).obj()
        val document = details.getValue("items").jsonArray.single().jsonObject
        assertEquals(initial.field("content"), document.getValue("currentValue").jsonObject.field("content"))
        val changes = Json.parseToJsonElement(client.api("GET", "$root/changes").bodyAsText()).jsonArray
        val change = changes.single { it.jsonObject.field("entityType") == "design-document" }.jsonObject
        assertEquals("created", change.field("operation"))
        val reverted = client.api(
            "POST",
            "$root/changes/${change.field("changeId")}/revert",
            "{}",
            baseRevision = change.field("editRevision"),
        )
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.api("GET", path).status)
        val replacement = client.api("POST", path, command).obj()
        assertTrue(initial.field("documentId") != replacement.field("documentId"))
        val stale = client.api("PUT", path, body("content" to "Old", "editToken" to initial.field("editToken")))
        assertEquals("DOCUMENT_EDIT_CONFLICT", stale.obj().field("code"))
        assertEquals(HttpStatusCode.OK, client.api("PATCH", root, body("description" to "Keep this change")).status)
        val selected = client.api("GET", "$root/changes/actions?source=documentation").obj()
        assertEquals(1, selected.getValue("items").jsonArray.size)
        val selectedSources = selected.getValue("summary").jsonObject.getValue("sources").jsonObject
        assertEquals("1", selectedSources.field("documentation"))
        assertEquals("1", selectedSources.field("components"))
        val cursor = client.api("GET", root).obj()
        val reset = client.api(
            "POST",
            "$root/changes/revert-draft",
            buildJsonObject {
                put("draftId", cursor.field("draftId"))
                put("draftRevision", cursor.getValue("draftRevision"))
                put("source", "documentation")
            }.toString(),
        )
        assertEquals(HttpStatusCode.OK, reset.status, reset.bodyAsText())
        assertEquals(HttpStatusCode.NotFound, client.api("GET", path).status)
        assertEquals("Keep this change", client.api("GET", root).obj().field("description"))
        val remaining = client.api("GET", "$root/changes/actions?source=components").obj()
        assertEquals("design-system", remaining.getValue("items").jsonArray.single().jsonObject.field("entityType"))
    }

    @Test
    fun `invalid and unauthorized document commands leave source unchanged`() = withService {
        val system = client.api(
            "POST",
            "/api/design-systems",
            body("name" to "Validation docs", "projectName" to "docs"),
        ).obj()
        val path = "/api/design-systems/${system.field("id")}/documents/design"
        val initial = client.api("GET", path).obj()
        val valid = body("content" to "Changed", "editToken" to initial.field("editToken"))
        assertEquals(HttpStatusCode.BadRequest, client.api("PUT", path, valid, key = "").status)
        assertEquals(HttpStatusCode.BadRequest, client.api("PUT", path, body("content" to "Changed")).status)
        assertEquals(
            HttpStatusCode.BadRequest,
            client.api("PUT", path, body("content" to "x", "editToken" to "bad")).status,
        )
        val oversized = client.api(
            "PUT",
            path,
            body("content" to "я".repeat(131073), "editToken" to initial.field("editToken")),
        )
        assertEquals(422, oversized.status.value, oversized.bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, client.api("PUT", path, valid, role = "viewer").status)
        assertEquals(HttpStatusCode.NotFound, client.api("GET", path, project = "foreign-project").status)
        assertEquals(initial.field("content"), client.api("GET", path).obj().field("content"))
    }

    @Test
    fun `journal compacts returned text and stale revert cannot replace a later edit`() = withService {
        val system = client.api(
            "POST",
            "/api/design-systems",
            body("name" to "Journal docs", "projectName" to "docs"),
        ).obj()
        val root = "/api/design-systems/${system.field("id")}"
        val path = "$root/documents/design"
        val initial = client.api("GET", path).obj()
        assertEquals("[]", client.api("GET", "$root/changes").bodyAsText())
        val first = client.api("PUT", path, body("content" to "First", "editToken" to initial.field("editToken"))).obj()
        val old = Json.parseToJsonElement(client.api("GET", "$root/changes").bodyAsText()).jsonArray.single().jsonObject
        val second = client.api("PUT", path, body("content" to "Second", "editToken" to first.field("editToken"))).obj()
        val stale = client.api(
            "POST",
            "$root/changes/${old.field("changeId")}/revert",
            "{}",
            baseRevision = old.field("editRevision"),
        )
        assertEquals("DRAFT_CHANGE_STALE", stale.obj().field("code"))
        val restored = client.api(
            "PUT",
            path,
            body("content" to initial.field("content"), "editToken" to second.field("editToken")),
        ).obj()
        assertEquals("[]", client.api("GET", "$root/changes").bodyAsText())
        assertTrue(initial.field("editToken") != restored.field("editToken"))
        val before = client.api("GET", root).obj().field("draftRevision")
        val unchanged = client.api(
            "PUT",
            path,
            body("content" to restored.field("content"), "editToken" to restored.field("editToken")),
        ).obj()
        assertEquals(restored.field("editToken"), unchanged.field("editToken"))
        assertEquals(before, client.api("GET", root).obj().field("draftRevision"))
    }

    @Test
    fun `failure while initializing the template rolls back the entire system`() = withService { postgres ->
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { sql ->
                sql.execute(
                    "CREATE FUNCTION reject_test_document() RETURNS trigger LANGUAGE plpgsql AS " +
                        "'BEGIN RAISE EXCEPTION ''test template failure'' USING ERRCODE = ''23514''; END'",
                )
                sql.execute(
                    "CREATE TRIGGER reject_test_document BEFORE INSERT ON design_system_documents " +
                        "FOR EACH ROW EXECUTE FUNCTION reject_test_document()",
                )
            }
        }
        val response = client.api("POST", "/api/design-systems", body("name" to "Atomic docs", "projectName" to "docs"))
        assertEquals(HttpStatusCode.BadRequest, response.status, response.bodyAsText())
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { sql ->
                sql.executeQuery("SELECT count(*) FROM design_systems WHERE project_id = 'docs-project'").use { rows ->
                    rows.next()
                    assertEquals(0, rows.getInt(1))
                }
            }
        }
    }

    @Test
    fun `stale creation is rejected while a new draft still has no document`() = withService { postgres ->
        val (system, draft) = legacySystem(postgres)
        val root = "/api/design-systems/$system"
        val path = "$root/documents/design"
        val name = "https://example.test/`` R&amp;D"
        assertEquals(HttpStatusCode.OK, client.api("PATCH", root, body("name" to name)).status)
        val cursor = client.api("GET", root).obj()
        val publication = client.api(
            "POST",
            "$root/versions",
            """{"draftId":"$draft","draftRevision":${cursor.field("draftRevision")},"version":"1.0.0"}""",
        )
        assertEquals(HttpStatusCode.Created, publication.status, publication.bodyAsText())
        val stale = client.api("POST", path, body("expectedDraftId" to draft.toString()))
        assertEquals("DRAFT_STALE", stale.obj().field("code"))
        assertEquals(HttpStatusCode.NotFound, client.api("GET", path).status)
        val metadata = client.api("GET", "$root?version=1.0.0")
        assertEquals(HttpStatusCode.OK, metadata.status, metadata.bodyAsText())
        val boundary = Json.parseToJsonElement(requireNotNull(metadata.headers["X-DS-Read-Context"])).jsonObject
        assertEquals(draft.toString(), boundary.field("versionId"))
        assertEquals("1.0.0", boundary.field("version"))
        val missing = client.api("GET", "$path?version=1.0.0")
        assertEquals("DOCUMENT_NOT_FOUND", missing.obj().field("code"))
        for (invalidPath in listOf(
            "$path?version=99.0.0",
            "/api/design-systems/${UUID.randomUUID()}/documents/design",
        )) {
            val unavailable = client.api("GET", invalidPath)
            assertEquals(HttpStatusCode.NotFound, unavailable.status)
            assertTrue(unavailable.obj()["code"]?.jsonPrimitive?.content != "DOCUMENT_NOT_FOUND")
        }
        val next = client.api("GET", root).obj().field("draftId")
        val added = client.api("POST", path, body("expectedDraftId" to next))
        assertEquals(HttpStatusCode.Created, added.status)
        assertEquals("# ``` $name ```", added.obj().field("content").lineSequence().first())
        assertEquals(HttpStatusCode.NotFound, client.api("GET", "$path?versionId=$draft").status)
        val publishedWrite = client.api(
            "PUT",
            "$path?versionId=$draft",
            body("content" to "x", "editToken" to added.obj().field("editToken")),
        )
        assertEquals("READ_ONLY_VERSION", publishedWrite.obj().field("code"))
    }

    @Test
    fun `revert invalidates the old token and its metadata survives publication`() = withService { postgres ->
        val system = client.api(
            "POST",
            "/api/design-systems",
            body("name" to "Revert docs", "projectName" to "docs"),
        ).obj()
        val root = "/api/design-systems/${system.field("id")}"
        val path = "$root/documents/design"
        val initial = client.api("GET", path).obj()
        val saved = client.api(
            "PUT",
            path,
            body("content" to "Changed", "editToken" to initial.field("editToken")),
        ).obj()
        val change = Json.parseToJsonElement(
            client.api("GET", "$root/changes").bodyAsText(),
        ).jsonArray.single().jsonObject
        val revert = client.api(
            "POST",
            "$root/changes/${change.field("changeId")}/revert",
            "{}",
            baseRevision = change.field("editRevision"),
            actor = "docs-reverter",
        )
        assertEquals(HttpStatusCode.OK, revert.status, revert.bodyAsText())
        val restored = client.api("GET", path).obj()
        assertEquals(initial.field("content"), restored.field("content"))
        assertEquals("docs-reverter", restored.field("updatedBy"))
        assertTrue(saved.field("editToken") != restored.field("editToken"))
        val stale = client.api("PUT", path, body("content" to "Lost revert", "editToken" to saved.field("editToken")))
        assertEquals("DOCUMENT_EDIT_CONFLICT", stale.obj().field("code"))
        assertEquals(initial.field("content"), client.api("GET", path).obj().field("content"))

        importFixtureCore(postgres)
        assertEquals(HttpStatusCode.OK, client.api("PATCH", root, body("description" to "To publish")).status)
        val cursor = client.api("GET", root).obj()
        val publishBody = buildJsonObject {
            put("version", "1.0.0")
            put("draftId", cursor.field("draftId"))
            put("draftRevision", cursor.getValue("draftRevision"))
        }
        val published = client.api("POST", "$root/versions", publishBody.toString())
        assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())

        val historical = client.api("GET", "$path?version=1.0.0").obj()
        val nextDraft = client.api("GET", path).obj()
        for (inherited in listOf(historical, nextDraft)) {
            for (field in listOf("content", "updatedBy", "updatedAt")) {
                assertEquals(restored.field(field), inherited.field(field), field)
            }
        }
        assertEquals("true", historical.field("readOnly"))
        val nextToken = requireNotNull(DesignDocumentEditToken.parse(nextDraft.field("editToken")))
        assertEquals(nextDraft.field("versionId"), nextToken.draftId.toString())
        assertEquals(0L, nextToken.revision)
        val nextSave = client.api(
            "PUT",
            path,
            body("content" to "New draft text", "editToken" to nextDraft.field("editToken")),
        )
        assertEquals(HttpStatusCode.OK, nextSave.status, nextSave.bodyAsText())
        val afterEdit = client.api("GET", "$path?version=1.0.0").obj()
        assertEquals(historical, afterEdit)
    }

    private fun legacySystem(postgres: IsolatedPostgresDatabase): Pair<UUID, UUID> {
        val system = UUID.randomUUID()
        val baseline = UUID.randomUUID()
        val draft = UUID.randomUUID()
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { sql ->
                sql.execute(
                    "INSERT INTO design_systems(id,project_name,project_id) VALUES ('$system','docs','docs-project')",
                )
                sql.execute(
                    "INSERT INTO design_system_versions(id,design_system_id,status," +
                        "sequence_number,revision,published_at) " +
                        "VALUES ('$baseline','$system','baseline',0,0,NULL)",
                )
                sql.execute(
                    "INSERT INTO design_system_revisions(design_system_id,design_system_version_id," +
                        "version_sequence_number,name,deleted) VALUES ('$system','$baseline',0,'Legacy docs',false)",
                )
                sql.execute(
                    "INSERT INTO design_system_versions(id,design_system_id,status," +
                        "sequence_number,revision,published_at) " +
                        "VALUES ('$draft','$system','draft',1,0,NULL)",
                )
            }
            connection.commit()
        }
        return system to draft
    }

    private fun withService(block: suspend ApplicationTestBuilder.(IsolatedPostgresDatabase) -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            ComponentSeedFixture.seed(postgres.jdbcUrl, postgres.username, postgres.password)
            runTestWithRealTime(timeout = 240.seconds) {
                runTestApplication {
                    application {
                        partialCatalogModule(
                            DsServiceConfiguration(
                                port = 0, databaseUrl = postgres.jdbcUrl, databaseUser = postgres.username,
                                databasePassword = postgres.password, databasePoolSize = 4,
                                databaseConnectionTimeoutMs = 5_000, authorizationPolicyPath = null,
                                runFlyway = true, adoptExistingSchema = false, expectedSchemaFingerprint = null,
                            ),
                        )
                    }
                    block(postgres)
                }
            }
        }
    }

    private suspend fun HttpClient.api(
        method: String,
        path: String,
        body: String? = null,
        key: String = UUID.randomUUID().toString(),
        writeOnly: Boolean = false,
        baseRevision: String? = null,
        role: String = "owner",
        project: String = "docs-project",
        actor: String = "docs-owner",
    ): HttpResponse = request(path) {
        this.method = HttpMethod.parse(method)
        header("X-Project-Id", project)
        header("X-User-Id", actor)
        header("X-Project-Role", role)
        if (writeOnly) {
            header("X-Actor-Type", "personal_access_token")
            header("X-Personal-Access-Token-Id", "docs-pat")
            header("X-Project-Scopes", "design-systems:write")
        } else {
            header("X-Actor-Type", "user")
        }
        header("Idempotency-Key", key)
        baseRevision?.let { header("X-DS-Base-Revision", it) }
        body?.let {
            contentType(ContentType.Application.Json)
            setBody(it)
        }
    }

    private fun body(vararg entries: Pair<String, String>): String = buildJsonObject {
        entries.forEach { (key, value) -> put(key, value) }
    }.toString()

    private suspend fun HttpResponse.obj(): JsonObject {
        assertTrue(status.value in 200..499, bodyAsText())
        return Json.parseToJsonElement(bodyAsText()).jsonObject
    }

    private fun JsonObject.field(name: String): String = getValue(name).jsonPrimitive.content
}
