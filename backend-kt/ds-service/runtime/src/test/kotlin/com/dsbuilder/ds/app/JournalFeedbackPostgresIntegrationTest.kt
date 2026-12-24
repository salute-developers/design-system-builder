package com.dsbuilder.ds.app

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Регрессии создания размеров и порядка действий после перемещения участников пакета. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalFeedbackPostgresIntegrationTest {
    @Test
    fun `size creation absorbs edits while theme keeps its original position`() {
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
                val seed = api.seed(0).getValue("new").jsonObject
                val root = "/api/design-systems/${seed.text("system")}"
                val sizes = "$root/tenants/${seed.text("tenant")}/size-tokens"
                val theme = api.get("$root/changes/actions?source=themes").jsonObject.items().single()
                val token = api.call(
                    "POST",
                    sizes,
                    """{"kind":"radius","name":"journal","valuePx":4}""",
                ).jsonObject.getValue("created").jsonArray.single().jsonObject.text("tokenId")
                val creation = api.get("$root/changes/actions?source=sizes").jsonObject.items().single()
                api.call("PUT", "$sizes/$token/value", """{"valuePx":8}""")
                api.call("PATCH", "$root/tokens/$token", """{"description":"Useful description"}""")
                val page = api.get("$root/changes/actions?limit=1").jsonObject
                val action = page.items().single()
                assertEquals(creation.text("actionId"), action.text("actionId"))
                assertEquals("token", action.text("entityType"))
                assertEquals("created", action.text("operation"))
                val next = api.get("$root/changes/actions?limit=1&cursor=${encode(page.text("nextCursor"))}")
                    .jsonObject.items().single()
                assertEquals(theme.text("actionId"), next.text("actionId"))
                assertEquals(theme.text("changedAt"), next.text("changedAt"))
                val snapshot = encode(page.text("snapshot"))
                val details = api.get("$root/changes/actions/${action.text("actionId")}?snapshot=$snapshot").jsonObject
                assertEquals(4, details.getValue("items").jsonArray.size)
                val context = api.get(root).jsonObject
                api.call(
                    "POST",
                    "$root/changes/actions/${action.text("actionId")}/revert",
                    JsonObject(
                        context.filterKeys { it == "draftId" } +
                            ("fingerprint" to details.getValue("fingerprint")),
                    ).toString(),
                )
                assertTrue(api.get("$root/changes/actions?source=sizes").jsonObject.items().isEmpty())
                assertEquals(
                    theme.text("changedAt"),
                    api.get("$root/changes/actions?source=themes")
                        .jsonObject.items().single().text("changedAt"),
                )
            }
        }
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.items() = getValue("items").jsonArray.map { it.jsonObject }
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
}
