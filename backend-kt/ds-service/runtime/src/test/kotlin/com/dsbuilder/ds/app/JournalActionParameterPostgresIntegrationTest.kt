package com.dsbuilder.ds.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Одинаковые два поля дают две самостоятельные строки или одно пакетное действие. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionParameterPostgresIntegrationTest {
    @Test
    fun `native stop reorder is one standalone action with successful full revert`() {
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
                val token = api.call(
                    "POST",
                    "$root/tokens",
                    """{"name":"journal.native-gradient","type":"gradient"}""",
                ).jsonObject.getValue("id").jsonPrimitive.content
                val before = Json.parseToJsonElement(
                    """[{"kind":"linear","angle":45,"colors":["#FF0000FF","#0000FFFF"],"locations":[0,1]}]""",
                )
                val after = Json.parseToJsonElement(
                    """[{"kind":"linear","angle":45,"colors":["#0000FFFF","#FF0000FF"],"locations":[0,1]}]""",
                )
                val ids = listOf("ios", "android").map { platform ->
                    api.call(
                        "POST",
                        "$root/token-values",
                        """{"tokenId":"$token","tenantId":"$tenant",
                        "platform":"$platform","mode":"light","value":$before}""",
                    )
                        .jsonObject.getValue("id").jsonPrimitive.content
                }
                val cursor = api.get(root).jsonObject
                api.call(
                    "POST",
                    "$root/versions",
                    JsonObject(
                        cursor.filterKeys { it in setOf("draftId", "draftRevision") } +
                            ("version" to JsonPrimitive("1.0.1")),
                    ).toString(),
                )
                for (id in ids) {
                    val original = api.get("$root/token-values/$id").jsonObject.getValue("value")
                    api.call("PATCH", "$root/token-values/$id", JsonObject(mapOf("value" to after)).toString())
                    val page = api.get("$root/changes/actions?limit=10").jsonObject
                    val summary = page.getValue("summary").jsonObject
                    assertEquals("1", summary.getValue("total").jsonPrimitive.content)
                    assertEquals("1", summary.getValue("sources").jsonObject.getValue("colors").jsonPrimitive.content)
                    val item = page.getValue("items").jsonArray.single().jsonObject
                    assertEquals("false", item.getValue("grouped").jsonPrimitive.content)
                    assertEquals(kotlinx.serialization.json.JsonNull, item.getValue("path"))
                    val snapshot = page.getValue("snapshot").jsonPrimitive.content
                    val actionId = item.getValue("actionId").jsonPrimitive.content
                    val detail = api.get("$root/changes/actions/$actionId?snapshot=$snapshot").jsonObject
                        .getValue("items").jsonArray.single().jsonObject
                    val target = JsonObject(
                        mapOf(
                            "entityType" to detail.getValue("entityType"),
                            "entityId" to detail.getValue("entityId"),
                            "expectedRevision" to detail.getValue("editRevision"),
                        ),
                    )
                    api.call(
                        "POST",
                        "$root/changes/revert-by-address",
                        JsonObject(
                            mapOf(
                                "draftId" to page.getValue("context").jsonObject.getValue("draftId"),
                                "targets" to JsonArray(listOf(target)),
                            ),
                        ).toString(),
                    )
                    assertEquals(original, api.get("$root/token-values/$id").jsonObject.getValue("value"))
                    assertTrue(api.get("$root/changes/actions").jsonObject.getValue("items").jsonArray.isEmpty())
                }
            }
        }
    }

    @Test
    fun `standalone and batch typography edits agree with their counters and details`() {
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
                val value = api.get("$root/tenants/$tenant/token-values?types=typography").jsonArray
                    .first { it.jsonObject["platform"]?.jsonPrimitive?.content == "web" }.jsonObject
                val changed = editTypography(value.getValue("value"))
                val valueId = value.getValue("id").jsonPrimitive.content
                api.call("PATCH", "$root/token-values/$valueId", JsonObject(mapOf("value" to changed)).toString())
                suspend fun assertCount(expected: Int): JsonObject {
                    val page = api.get("$root/changes/actions?limit=10").jsonObject
                    val summary = api.get("$root/changes/summary").jsonObject
                    val total = page.getValue("summary").jsonObject.getValue("total").jsonPrimitive.content.toInt()
                    assertEquals(expected, total)
                    assertEquals(page.getValue("summary"), summary)
                    assertEquals(
                        expected,
                        summary.getValue("sources").jsonObject
                            .getValue("typography").jsonPrimitive.content.toInt(),
                    )
                    return page
                }
                val standalone = assertCount(2)
                assertTrue(
                    standalone.getValue("items").jsonArray.all {
                        it.jsonObject.getValue("grouped").jsonPrimitive.content == "false"
                    },
                )
                val reset = api.get(root).jsonObject.filterKeys { it in setOf("draftId", "draftRevision") }
                api.call("POST", "$root/changes/revert-draft", JsonObject(reset).toString())
                val identity = value.filterKeys { it in setOf("tokenId", "platform", "mode") }
                val selected = JsonArray(listOf(JsonObject(identity + ("value" to changed))))
                val revision = api.get("$root/tenants/$tenant").jsonObject.getValue("editRevision")
                val payload = JsonObject(mapOf("editRevision" to revision, "values" to selected))
                api.call("PUT", "$root/tenants/$tenant/token-values", payload.toString())
                val batch = assertCount(1)
                val action = batch.getValue("items").jsonArray.single().jsonObject
                val actionId = action.getValue("actionId").jsonPrimitive.content
                val snapshot = batch.getValue("snapshot").jsonPrimitive.content
                val details = api.get("$root/changes/actions/$actionId?snapshot=$snapshot").jsonObject
                val member = details.getValue("items").jsonArray.single().jsonObject
                assertEquals(changed, member.getValue("currentValue").jsonObject.getValue("value"))
                assertTrue(member.getValue("previousValue") != member.getValue("currentValue"))
                val current = api.get(root).jsonObject
                val publish = JsonObject(
                    current.filterKeys { it in setOf("draftId", "draftRevision") } +
                        ("version" to JsonPrimitive("1.0.1")),
                )
                val version = api.call("POST", "$root/versions", publish.toString()).jsonObject
                    .getValue("id").jsonPrimitive.content
                val published = api.get("$root/changes/actions?versionId=$version").jsonObject
                val publishedAction = published.getValue("items").jsonArray.single().jsonObject
                assertEquals(actionId, publishedAction.getValue("actionId").jsonPrimitive.content)
                val publishedSnapshot = published.getValue("snapshot").jsonPrimitive.content
                val historical = api.get(
                    "$root/changes/actions/$actionId?versionId=$version&snapshot=$publishedSnapshot",
                ).jsonObject
                assertEquals(details.getValue("fingerprint"), historical.getValue("fingerprint"))
            }
        }
    }

    private fun editTypography(value: JsonElement): JsonElement = when (value) {
        is JsonArray -> JsonArray(listOf(editTypography(value.single())))
        is JsonObject -> JsonObject(
            value + mapOf(
                "fontSize" to JsonPrimitive("31px"), "lineHeight" to JsonPrimitive("41px"),
            ),
        )
        is JsonPrimitive -> JsonPrimitive(editTypography(Json.parseToJsonElement(value.content)).toString())
        else -> error("Unknown typography value")
    }
}
