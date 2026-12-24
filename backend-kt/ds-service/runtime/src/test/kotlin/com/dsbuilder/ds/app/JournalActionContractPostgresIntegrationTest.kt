package com.dsbuilder.ds.app

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Границы страниц, фактический контекст, стабильная публикация и закрытый публичный журнал. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionContractPostgresIntegrationTest {
    @Test
    fun `page contracts stay bound to the selected publication and reject public reads`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication(postgres) {
                application {
                    partialCatalogModule(
                        DsServiceConfiguration(
                            0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000,
                            null, false, false, null,
                        ),
                    )
                }
                val api = JournalHttpFixture(client)
                val fixture = api.seed(9).getValue("published").jsonObject
                val owner = fixture.getValue("system").jsonPrimitive.content
                val tenant = fixture.getValue("tenant").jsonPrimitive.content
                val root = "/api/design-systems/$owner"
                val response = api.request("GET", "$root/changes/actions")
                val page = Json.parseToJsonElement(response.bodyAsText()).jsonObject
                assertEquals("50", response.headers["X-DS-Page-Limit"])
                assertEquals(page.getValue("context"), Json.parseToJsonElement(response.headers["X-DS-Read-Context"]!!))
                val id = page.getValue("items").jsonArray.first().jsonObject.getValue("actionId").jsonPrimitive.content
                val snapshot = page.getValue("snapshot").jsonPrimitive.content
                val detailPath = "$root/changes/actions/$id?snapshot=$snapshot"
                for (limit in listOf("0", "201", "-1", "word", "1.5")) {
                    val invalid = api.request("GET", "$root/changes/actions?limit=$limit")
                    assertEquals(HttpStatusCode.BadRequest, invalid.status, invalid.bodyAsText())
                    assertEquals(HttpStatusCode.BadRequest, api.request("GET", "$detailPath&limit=$limit").status)
                }
                for (source in listOf("unknown", "colors&source=palette")) {
                    val invalid = api.request("GET", "$root/changes/actions?source=$source")
                    assertEquals(HttpStatusCode.BadRequest, invalid.status, invalid.bodyAsText())
                }
                assertEquals("200", api.request("GET", "$root/changes/actions?limit=200").headers["X-DS-Page-Limit"])
                val detail = api.request("GET", detailPath)
                val details = Json.parseToJsonElement(detail.bodyAsText()).jsonObject
                assertEquals("50", detail.headers["X-DS-Page-Limit"])
                assertEquals(
                    details.getValue("context"),
                    Json.parseToJsonElement(detail.headers["X-DS-Read-Context"]!!),
                )
                val foreign = "$root/changes/actions/g_${UUID.randomUUID()}?snapshot=$snapshot"
                assertEquals(HttpStatusCode.NotFound, api.request("GET", foreign).status)
                assertEquals(
                    HttpStatusCode.Forbidden,
                    api.request("GET", "$root/changes/actions", role = "none").status,
                )
                val current = api.get(root).jsonObject
                val publish = JsonObject(
                    current.filterKeys { it in setOf("draftId", "draftRevision") } +
                        ("version" to JsonPrimitive("1.0.1")),
                )
                val version = api.call("POST", "$root/versions", publish.toString()).jsonObject
                    .getValue("id").jsonPrimitive.content
                val first = api.get("$root/changes/actions?versionId=$version&limit=2").jsonObject
                val cursor = first.getValue("nextCursor").jsonPrimitive.content
                val value = api.get("$root/tenants/$tenant/token-values?types=color").jsonArray
                    .first { "paletteRef" !in it.jsonObject && "sourceValue" !in it.jsonObject }
                    .jsonObject.getValue("id").jsonPrimitive.content
                api.call("PATCH", "$root/token-values/$value", """{"value":["#345678"]}""")
                val next = api.get("$root/changes/actions?versionId=$version&limit=2&cursor=$cursor").jsonObject
                assertEquals(first.getValue("snapshot"), next.getValue("snapshot"))
                assertEquals(version, next.getValue("context").jsonObject.getValue("versionId").jsonPrimitive.content)
                assertTrue(next["summary"] == null || next["summary"].toString() == "null")
                api.call("PATCH", root, """{"visibility":"public"}""")
                val public = client.get("$root/changes/actions?versionId=$version") {
                    header("X-DS-Public-Read", "true")
                    header("X-Project-Id", "performance-project")
                    header("X-DS-Expected-Design-System", owner)
                    header("X-DS-Public-Kind", "BOUNDARY")
                    header("X-DS-Public-Method", "GET")
                    header("X-DS-Public-Path", "/api/design-systems/{designSystemId}/changes/actions")
                    header("X-DS-Public-Permission", "design-systems:read")
                }
                assertEquals(HttpStatusCode.Forbidden, public.status, public.bodyAsText())
                val beforeReset = api.get(root).jsonObject
                val reset = JsonObject(beforeReset.filterKeys { it in setOf("draftId", "draftRevision") })
                api.call("POST", "$root/changes/revert-draft", reset.toString())
                val afterReset = api.get(root).jsonObject
                for (field in listOf("visibility", "coreSelectionRevision", "coreReleases")) {
                    assertEquals(beforeReset[field], afterReset[field])
                }
                assertEquals("public", afterReset.getValue("visibility").jsonPrimitive.content)
            }
        }
    }
}
