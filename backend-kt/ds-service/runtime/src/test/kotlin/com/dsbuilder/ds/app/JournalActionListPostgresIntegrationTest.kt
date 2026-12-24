package com.dsbuilder.ds.app

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Список действий и прежний HTTP-массив читаются на одной мигрированной PostgreSQL. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionListPostgresIntegrationTest {
    @Test
    fun `later color edits in a new theme remain visible and source reset removes the whole new token`() {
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
                val fixture = api.seed(0).getValue("new").jsonObject
                val owner = fixture.getValue("system").jsonPrimitive.content
                val tenant = fixture.getValue("tenant").jsonPrimitive.content
                val root = "/api/design-systems/$owner"
                val values = listOf("web", "ios", "android").flatMap { platform ->
                    listOf("light", "dark").map { mode ->
                        JsonObject(
                            mapOf(
                                "platform" to JsonPrimitive(platform),
                                "mode" to JsonPrimitive(mode),
                                "value" to JsonArray(listOf(JsonPrimitive("#FFFFFF"))),
                            ),
                        )
                    }
                }
                val created = api.call(
                    "POST",
                    "$root/tenants/$tenant/color-tokens",
                    JsonObject(
                        mapOf(
                            "editRevision" to api.get("$root/tenants/$tenant").jsonObject.getValue("editRevision"),
                            "type" to JsonPrimitive("color"),
                            "group" to JsonPrimitive("text"),
                            "name" to JsonPrimitive("journal-new"),
                            "members" to JsonArray(
                                listOf(
                                    JsonObject(
                                        mapOf(
                                            "name" to JsonPrimitive("text.default.journal-new"),
                                            "values" to JsonArray(values),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toString(),
                ).jsonObject
                val tokenId = created.getValue("value").jsonObject.getValue("members").jsonArray.single()
                    .jsonObject.getValue("tokenId").jsonPrimitive.content
                val creation = api.get("$root/changes/actions?source=colors").jsonObject
                    .getValue("items").jsonArray.single().jsonObject.getValue("actionId").jsonPrimitive.content
                val addresses = api.get("$root/tenants/$tenant/token-values?types=color").jsonArray.filter {
                    it.jsonObject.getValue("tokenId").jsonPrimitive.content == tokenId &&
                        it.jsonObject.getValue("mode").jsonPrimitive.content == "light"
                }
                assertEquals(3, addresses.size)
                for (value in addresses) {
                    val id = value.jsonObject.getValue("id").jsonPrimitive.content
                    api.call("PATCH", "$root/token-values/$id", """{"value":["#123456"]}""")
                }
                val before = api.get("$root/changes/actions?source=colors").jsonObject
                assertEquals(4, before.getValue("items").jsonArray.size)
                val summary = before.getValue("summary").jsonObject
                assertEquals("4", summary.getValue("sources").jsonObject.getValue("colors").jsonPrimitive.content)
                assertEquals("5", summary.getValue("total").jsonPrimitive.content)
                val snapshot = java.net.URLEncoder.encode(before.getValue("snapshot").jsonPrimitive.content, "UTF-8")
                val details = api.get("$root/changes/actions/$creation?snapshot=$snapshot").jsonObject
                val request = JsonObject(
                    mapOf(
                        "draftId" to before.getValue("context").jsonObject.getValue("draftId"),
                        "fingerprint" to details.getValue("fingerprint"),
                    ),
                )
                val currentValues = api.get("$root/tenants/$tenant/token-values?types=color")
                val refused = api.request("POST", "$root/changes/actions/$creation/revert", request.toString())
                assertEquals(HttpStatusCode.Conflict, refused.status)
                assertTrue(refused.bodyAsText().contains("REVERT_DEPENDENCY_CONFLICT"))
                assertEquals(before, api.get("$root/changes/actions?source=colors"))
                assertEquals(currentValues, api.get("$root/tenants/$tenant/token-values?types=color"))
                val reset = JsonObject(
                    before.getValue("context").jsonObject.filterKeys { it in setOf("draftId", "draftRevision") } +
                        ("source" to JsonPrimitive("colors")),
                )
                api.call("POST", "$root/changes/revert-draft", reset.toString())
                assertTrue(
                    api.get("$root/changes/actions?source=colors").jsonObject.getValue("items").jsonArray.isEmpty(),
                )
                assertTrue(
                    api.get("$root/tenants/$tenant/token-values?types=color").jsonArray.none {
                        it.jsonObject.getValue("tokenId").jsonPrimitive.content == tokenId
                    },
                )
                val remaining = api.get("$root/changes/actions").jsonObject.getValue("items").jsonArray
                assertEquals(1, remaining.size)
                assertEquals("tenant", remaining.single().jsonObject.getValue("entityType").jsonPrimitive.content)
            }
        }
    }

    @Test
    fun `created typography style can be reverted as one group without component references`() {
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
                for ((_, seed) in api.seed(0)) {
                    val fixture = seed.jsonObject
                    val owner = fixture.getValue("system").jsonPrimitive.content
                    val tenant = fixture.getValue("tenant").jsonPrimitive.content
                    val root = "/api/design-systems/$owner"
                    api.call(
                        "POST",
                        "$root/tenants/$tenant/typography-styles",
                        """{"group":"header","size":"hxlmedium"}""",
                    )
                    val page = api.get("$root/changes/actions?source=typography").jsonObject
                    val item = page.getValue("items").jsonArray.single().jsonObject
                    val id = item.getValue("actionId").jsonPrimitive.content
                    val snapshot = java.net.URLEncoder.encode(page.getValue("snapshot").jsonPrimitive.content, "UTF-8")
                    val details = api.get("$root/changes/actions/$id?snapshot=$snapshot").jsonObject
                    val body = JsonObject(
                        mapOf(
                            "draftId" to page.getValue("context").jsonObject.getValue("draftId"),
                            "fingerprint" to details.getValue("fingerprint"),
                        ),
                    )
                    api.call("POST", "$root/changes/actions/$id/revert", body.toString())
                    assertEquals(
                        0,
                        api.get("$root/changes/actions?source=typography").jsonObject
                            .getValue("items").jsonArray.size,
                    )
                    assertLaterTypographyEditIsProtected(api, root, tenant)
                }
            }
        }
    }

    /** Позднее значение другого пакета запрещает удаление родителя, весь отказ атомарен. */
    private suspend fun assertLaterTypographyEditIsProtected(api: JournalHttpFixture, root: String, tenant: String) {
        val styles = "$root/tenants/$tenant/typography-styles"
        val created = api.call("POST", styles, """{"group":"header","size":"latertypography"}""").jsonObject
        val tokenId = created.getValue("tokenIds").jsonArray.first().jsonPrimitive.content
        val original = api.get("$root/changes/actions?source=typography").jsonObject
            .getValue("items").jsonArray.single().jsonObject.getValue("actionId").jsonPrimitive.content
        api.call("PATCH", "$styles/$tokenId", """{"platform":"ios","size":31}""")
        val before = api.get("$root/changes/actions?source=typography").jsonObject
        val values = api.get("$root/tenants/$tenant/token-values?types=typography")
        val snapshot = java.net.URLEncoder.encode(before.getValue("snapshot").jsonPrimitive.content, "UTF-8")
        val details = api.get("$root/changes/actions/$original?snapshot=$snapshot").jsonObject
        val body = JsonObject(
            mapOf(
                "draftId" to before.getValue("context").jsonObject.getValue("draftId"),
                "fingerprint" to details.getValue("fingerprint"),
            ),
        )
        val response = api.request("POST", "$root/changes/actions/$original/revert", body.toString())
        assertEquals(HttpStatusCode.Conflict, response.status)
        assertTrue(response.bodyAsText().contains("REVERT_DEPENDENCY_CONFLICT"))
        assertEquals(before, api.get("$root/changes/actions?source=typography"))
        assertEquals(values, api.get("$root/tenants/$tenant/token-values?types=typography"))
    }

    @Test
    fun `source reset cancels unloaded actions preserves other sources and rejects a stale confirmation`() {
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
                val fixture = api.seed(12).getValue("published").jsonObject
                val owner = fixture.getValue("system").jsonPrimitive.content
                val root = "/api/design-systems/$owner"
                suspend fun page() = api.get("$root/changes/actions?source=colors&limit=1").jsonObject
                fun reset(page: JsonObject): String = JsonObject(
                    page.getValue("context").jsonObject.filterKeys { it in setOf("draftId", "draftRevision") } +
                        ("source" to JsonPrimitive("colors")),
                ).toString()
                val before = page()
                val summary = before.getValue("summary").jsonObject
                assertEquals("12", summary.getValue("sources").jsonObject.getValue("colors").jsonPrimitive.content)
                assertEquals(JsonArray(listOf(JsonPrimitive("colors"))), summary.getValue("affectedSources").jsonArray)
                val keep = api.call(
                    "POST",
                    "$root/tokens",
                    """{"name":"journal.keep-typography","type":"typography"}""",
                ).jsonObject.getValue("id").jsonPrimitive.content
                val stale = api.request("POST", "$root/changes/revert-draft", reset(before))
                assertEquals(HttpStatusCode.Conflict, stale.status)
                assertTrue(stale.bodyAsText().contains("DRAFT_CHANGED"))
                val current = page()
                assertEquals(
                    "12",
                    current.getValue("summary").jsonObject
                        .getValue("sources").jsonObject.getValue("colors").jsonPrimitive.content,
                )
                val request = reset(current)
                val key = java.util.UUID.randomUUID().toString()
                assertEquals(
                    HttpStatusCode.OK,
                    api.request(
                        "POST",
                        "$root/changes/revert-draft",
                        request,
                        idempotencyKey = key,
                    ).status,
                )
                assertEquals(
                    HttpStatusCode.OK,
                    api.request(
                        "POST",
                        "$root/changes/revert-draft",
                        request,
                        idempotencyKey = key,
                    ).status,
                )
                val remaining = api.get("$root/changes/actions").jsonObject
                val counts = remaining.getValue("summary").jsonObject.getValue("sources").jsonObject
                assertEquals("0", counts.getValue("colors").jsonPrimitive.content)
                assertEquals("1", counts.getValue("typography").jsonPrimitive.content)
                assertEquals(
                    keep,
                    remaining.getValue("items").jsonArray.single().jsonObject
                        .getValue("entityId").jsonPrimitive.content,
                )
                val invalid = JsonObject(
                    remaining.getValue("context").jsonObject.filterKeys { it in setOf("draftId", "draftRevision") } +
                        ("source" to JsonPrimitive("unknown")),
                )
                assertEquals(
                    HttpStatusCode.BadRequest,
                    api.request(
                        "POST",
                        "$root/changes/revert-draft",
                        invalid.toString(),
                    ).status,
                )
            }
        }
    }

    @Test
    fun `batch can only be reverted as a group and draft reset includes unloaded actions`() {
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
                val fixture = api.seed(0).getValue("published").jsonObject
                val owner = fixture.getValue("system").jsonPrimitive.content
                val tenant = fixture.getValue("tenant").jsonPrimitive.content
                val root = "/api/design-systems/$owner"
                val values = api.get("$root/tenants/$tenant/token-values?types=color").jsonArray
                    .filterNot { "paletteRef" in it.jsonObject || "sourceValue" in it.jsonObject }
                    .distinctBy { it.jsonObject.getValue("tokenId") }.take(2)
                val revision = api.get("$root/tenants/$tenant").jsonObject.getValue("editRevision")
                val body = JsonObject(
                    mapOf(
                        "editRevision" to revision,
                        "values" to JsonArray(
                            values.map { value ->
                                JsonObject(
                                    value.jsonObject.filterKeys { it in setOf("tokenId", "platform", "mode") } +
                                        ("value" to JsonArray(listOf(JsonPrimitive("#123456")))),
                                )
                            },
                        ),
                    ),
                )
                api.call("PUT", "$root/tenants/$tenant/token-values", body.toString())
                val page = api.get("$root/changes/actions").jsonObject
                assertEquals(1, page.getValue("summary").jsonObject.getValue("total").jsonPrimitive.content.toInt())
                val action = page.getValue("items").jsonArray.single().jsonObject
                val id = action.getValue("actionId").jsonPrimitive.content
                val snapshot = page.getValue("snapshot").jsonPrimitive.content
                val details = api.get("$root/changes/actions/$id?snapshot=$snapshot&limit=1").jsonObject
                val member = details.getValue("items").jsonArray.first().jsonObject
                val context = page.getValue("context").jsonObject
                val draft = context.getValue("draftId").jsonPrimitive.content
                val tokenIds = values.map { it.jsonObject.getValue("tokenId") }.distinct()
                suspend fun scopedTargets(ids: List<kotlinx.serialization.json.JsonElement>): JsonArray = api.call(
                    "POST",
                    "$root/changes/token-targets",
                    JsonObject(
                        mapOf(
                            "draftId" to JsonPrimitive(draft),
                            "tenantId" to JsonPrimitive(tenant),
                            "tokenIds" to JsonArray(ids),
                        ),
                    ).toString(),
                ).jsonObject.getValue("targets").jsonArray
                val scoped = scopedTargets(tokenIds)
                assertTrue(scoped.isNotEmpty())
                assertTrue(scoped.all { it.jsonObject["actionId"]?.jsonPrimitive?.content == id })
                assertTrue(scoped.all { it.jsonObject["actionFingerprint"] == details["fingerprint"] })
                assertEquals(2, tokenIds.size)
                run {
                    val partialScope = scopedTargets(tokenIds.take(1))
                    assertTrue(partialScope.isNotEmpty())
                    assertTrue(
                        partialScope.all {
                            val fingerprint = it.jsonObject["actionFingerprint"]
                            fingerprint == null || fingerprint.toString() == "null"
                        },
                    )
                }
                val address = JsonObject(
                    mapOf(
                        "draftId" to JsonPrimitive(draft),
                        "targets" to JsonArray(
                            listOf(
                                JsonObject(
                                    mapOf(
                                        "entityType" to member.getValue("entityType"),
                                        "entityId" to member.getValue("entityId"),
                                        "expectedRevision" to member.getValue("editRevision"),
                                    ),
                                ),
                            ),
                        ),
                    ),
                )
                val refused = api.request("POST", "$root/changes/revert-by-address", address.toString())
                assertEquals(HttpStatusCode.Conflict, refused.status)
                assertTrue(refused.bodyAsText().contains("GROUP_REVERT_REQUIRED"))
                val revert = JsonObject(
                    mapOf("draftId" to JsonPrimitive(draft), "fingerprint" to details.getValue("fingerprint")),
                )
                api.call("POST", "$root/changes/actions/$id/revert", revert.toString())
                assertEquals(0, api.get("$root/changes/actions").jsonObject.getValue("items").jsonArray.size)
                for (value in values) {
                    val valueId = value.jsonObject.getValue("id").jsonPrimitive.content
                    api.call("PATCH", "$root/token-values/$valueId", """{"value":["#654321"]}""")
                }
                val current = api.get(root).jsonObject
                val reset = JsonObject(current.filterKeys { it in setOf("draftId", "draftRevision") })
                api.call("POST", "$root/changes/revert-draft", reset.toString())
                assertEquals(0, api.get("$root/changes/actions").jsonObject.getValue("items").jsonArray.size)
            }
        }
    }

    @Test
    fun `later edits transfer a member and unrelated edits preserve the group fingerprint`() {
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
                val seed = api.seed(0).getValue("published").jsonObject
                val owner = seed.getValue("system").jsonPrimitive.content
                val tenant = seed.getValue("tenant").jsonPrimitive.content
                val root = "/api/design-systems/$owner"
                val values = api.get("$root/tenants/$tenant/token-values?types=color").jsonArray
                    .filterNot { "paletteRef" in it.jsonObject || "sourceValue" in it.jsonObject }.take(4)
                suspend fun save(selected: List<kotlinx.serialization.json.JsonElement>, color: String) {
                    val identityFields = setOf("tokenId", "platform", "mode")
                    val body = JsonObject(
                        mapOf(
                            "editRevision" to api.get("$root/tenants/$tenant").jsonObject.getValue("editRevision"),
                            "values" to JsonArray(
                                selected.map {
                                    val identity = it.jsonObject.filterKeys(identityFields::contains)
                                    JsonObject(identity + ("value" to JsonArray(listOf(JsonPrimitive(color)))))
                                },
                            ),
                        ),
                    )
                    api.call("PUT", "$root/tenants/$tenant/token-values", body.toString())
                }
                suspend fun group(page: JsonObject): JsonObject {
                    val action = page.getValue("items").jsonArray.first().jsonObject
                    val id = action.getValue("actionId").jsonPrimitive.content
                    val snapshot = page.getValue("snapshot").jsonPrimitive.content
                    return api.get("$root/changes/actions/$id?snapshot=$snapshot").jsonObject
                }
                save(values.take(2), "#123456")
                val first = group(api.get("$root/changes/actions?limit=1").jsonObject)
                save(values.drop(2), "#234567")
                val page = api.get("$root/changes/actions?limit=1").jsonObject
                val second = group(page)
                val nextCursor = page.getValue("nextCursor").jsonPrimitive.content
                val next = api.get("$root/changes/actions?limit=1&cursor=$nextCursor").jsonObject
                val nextId = next.getValue("items").jsonArray.single().jsonObject["actionId"]
                assertEquals(first.getValue("actionId"), nextId)
                val draft = page.getValue("context").jsonObject.getValue("draftId")
                suspend fun revert(detail: JsonObject) = api.request(
                    "POST",
                    "$root/changes/actions/${detail.getValue("actionId").jsonPrimitive.content}/revert",
                    JsonObject(mapOf("draftId" to draft, "fingerprint" to detail.getValue("fingerprint"))).toString(),
                )
                val changed = values.first().jsonObject.getValue("id").jsonPrimitive.content
                api.call("PATCH", "$root/token-values/$changed", """{"value":["#345678"]}""")
                assertEquals(HttpStatusCode.Conflict, revert(first).status)
                assertEquals(HttpStatusCode.OK, revert(second).status)
                val stalePage = api.request("GET", "$root/changes/actions?limit=1&cursor=$nextCursor")
                assertEquals(HttpStatusCode.Conflict, stalePage.status)
                val current = api.get("$root/changes/actions").jsonObject
                val id = first.getValue("actionId").jsonPrimitive.content
                val snapshot = current.getValue("snapshot").jsonPrimitive.content
                val remaining = api.get("$root/changes/actions/$id?snapshot=$snapshot").jsonObject
                assertEquals(1, remaining.getValue("items").jsonArray.size)
                assertEquals(HttpStatusCode.OK, revert(remaining).status)
                val last = api.get("$root/changes/actions").jsonObject.getValue("items").jsonArray
                assertEquals(1, last.size)
                assertEquals(changed, last.single().jsonObject.getValue("entityId").jsonPrimitive.content)
            }
        }
    }

    @Test
    fun `action pages preserve totals and legacy list stays an array`() {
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
                val root = "/api/design-systems/$owner/changes"
                val legacyPages = mutableListOf<kotlinx.serialization.json.JsonElement>()
                var legacyCursor: String? = null
                repeat(2) {
                    val suffix = legacyCursor?.let { "&cursor=$it" }.orEmpty()
                    val response = api.request("GET", "$root?limit=2$suffix")
                    assertEquals(HttpStatusCode.OK, response.status)
                    val body = response.bodyAsText()
                    assertEquals(2, Json.parseToJsonElement(body).jsonArray.size)
                    val headers = listOf("x-ds-read-context", "x-ds-page-limit", "x-ds-next-cursor")
                        .associateWith { JsonPrimitive(requireNotNull(response.headers[it])) }
                    legacyPages += JsonObject(
                        mapOf("body" to JsonPrimitive(body), "headers" to JsonObject(headers)),
                    )
                    legacyCursor = response.headers["x-ds-next-cursor"]
                }
                journalReport("dsb-journal-legacy-responses.json")
                    .writeText(kotlinx.serialization.json.JsonArray(legacyPages).toString())
                val first = api.get("$root/actions?limit=2").jsonObject
                assertEquals(2, first.getValue("items").jsonArray.size)
                assertEquals(9, first.getValue("summary").jsonObject.getValue("total").jsonPrimitive.content.toInt())
                val cursor = first.getValue("nextCursor").jsonPrimitive.content
                val encoded = String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8)
                assertEquals("true", Json.parseToJsonElement(encoded).jsonArray.last().jsonPrimitive.content)
                val actionId = first.getValue(
                    "items",
                ).jsonArray.first().jsonObject.getValue("actionId").jsonPrimitive.content
                val snapshot = first.getValue("snapshot").jsonPrimitive.content
                val details = api.get("$root/actions/$actionId?snapshot=$snapshot").jsonObject
                assertEquals(1, details.getValue("items").jsonArray.size)
                assertEquals(first.getValue("snapshot"), details.getValue("snapshot"))
                val next = api.get("$root/actions?limit=2&cursor=$cursor").jsonObject
                assertEquals(first.getValue("snapshot"), next.getValue("snapshot"))
                assertEquals(2, next.getValue("items").jsonArray.size)
                val firstIds = first.getValue("items").jsonArray.map { it.jsonObject.getValue("actionId") }.toSet()
                assertTrue(next.getValue("items").jsonArray.none { it.jsonObject.getValue("actionId") in firstIds })
                val foreign = api.request("GET", "$root/actions?limit=2&cursor=$cursor", project = "foreign")
                assertTrue(
                    foreign.status in setOf(HttpStatusCode.NotFound, HttpStatusCode.Forbidden),
                    foreign.bodyAsText(),
                )
            }
        }
    }
}
