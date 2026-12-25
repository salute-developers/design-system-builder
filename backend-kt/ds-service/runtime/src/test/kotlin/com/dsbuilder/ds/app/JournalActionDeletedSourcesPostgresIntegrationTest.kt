package com.dsbuilder.ds.app

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Удаление сохраняет предметный источник на первой и последующих страницах. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionDeletedSourcesPostgresIntegrationTest {
    @Test
    fun `deleted token types agree in summary filters and continuation`() {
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
                val owner = api.seed(0).getValue("published").jsonObject.getValue("system").jsonPrimitive.content
                val root = "/api/design-systems/$owner"
                val tokens = mutableListOf<String>()
                for (type in listOf("color", "gradient", "typography")) {
                    repeat(2) { index ->
                        tokens += api.call(
                            "POST", "$root/tokens",
                            """{"name":"journal.$type.$index","type":"$type"}""",
                        ).jsonObject.getValue("id").jsonPrimitive.content
                    }
                }
                val context = api.get(root).jsonObject
                val publish = JsonObject(
                    context.filterKeys { it in setOf("draftId", "draftRevision") } +
                        ("version" to JsonPrimitive("1.0.1")),
                )
                api.call("POST", "$root/versions", publish.toString())
                tokens.forEach { api.call("DELETE", "$root/tokens/$it") }
                val first = api.get("$root/changes/actions?limit=1").jsonObject
                val summary = first.getValue("summary").jsonObject
                assertEquals("6", summary.getValue("total").jsonPrimitive.content)
                assertEquals(summary, api.get("$root/changes/summary"))
                assertEquals("0", summary.getValue("sources").jsonObject.getValue("sizes").jsonPrimitive.content)
                for ((source, expected) in mapOf("colors" to 4, "typography" to 2)) {
                    var cursor: String? = null
                    val seen = hashSetOf<String>()
                    do {
                        val suffix = cursor?.let { "&cursor=$it" }.orEmpty()
                        val page = api.get("$root/changes/actions?source=$source&limit=1$suffix").jsonObject
                        page.getValue("items").jsonArray.forEach { raw ->
                            val action = raw.jsonObject
                            assertEquals("deleted", action.getValue("operation").jsonPrimitive.content)
                            assertEquals(
                                listOf(source),
                                action.getValue("sources").jsonArray.map {
                                    it.jsonPrimitive.content
                                },
                            )
                            assertTrue(seen.add(action.getValue("actionId").jsonPrimitive.content))
                        }
                        cursor = (page["nextCursor"] as? JsonPrimitive)?.content?.takeUnless { it == "null" }
                    } while (cursor != null)
                    assertEquals(expected, seen.size)
                }
            }
        }
    }
}
