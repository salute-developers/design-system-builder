package com.dsbuilder.ds.app

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Создание цветового токена остаётся одним серверным действием до публикации. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ColorTokenCreationJournalPostgresIntegrationTest {
    @Test
    fun `pages follow late creation edits without losing actions`() = withJournal { api, seeds, _ ->
        val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
        val alpha = scenario.create("alpha")
        val first = scenario.page().action()
        scenario.create("beta")
        val second = scenario.page().getValue("items").jsonArray.single {
            it.jsonObject.text("actionId") != first
        }.jsonObject.text("actionId")
        scenario.edit(alpha, "#123456")
        scenario.create("gamma")
        val third = scenario.page().getValue("items").jsonArray.single {
            it.jsonObject.text("actionId") !in setOf(first, second)
        }.jsonObject.text("actionId")
        assertActionPages(api, scenario, listOf(third, first, second))
    }

    @Test
    fun `cursor survives editing a nonfirst value of creation`() = withJournal { api, seeds, _ ->
        val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
        val alpha = scenario.create("alpha")
        val first = scenario.page().action()
        scenario.create("beta")
        val second = scenario.page().getValue("items").jsonArray.single {
            it.jsonObject.text("actionId") != first
        }.jsonObject.text("actionId")
        val value = api.get("${scenario.root}/tenants/${scenario.tenant}/token-values?types=color").jsonArray
            .filter { it.jsonObject.text("tokenId") == alpha }.maxBy { it.jsonObject.text("id") }.jsonObject
        scenario.edit(alpha, "#654321", value.text("mode"), listOf(value.text("platform")))
        assertActionPages(api, scenario, listOf(first, second))
    }

    @Test
    fun `gradient family deletion is represented as deletion on every page`() = withJournal { api, seeds, _ ->
        val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
        val gradient = api.get("${scenario.root}/tokens").jsonArray.map { it.jsonObject }.first {
            it.text("type") == "gradient" && it.text("name").startsWith("text.default.") &&
                !it.text("name").endsWith("-hover") && !it.text("name").endsWith("-active")
        }.text("id")
        api.call("DELETE", "${scenario.colors}/$gradient", """{"editRevision":0}""")
        val first = api.get("${scenario.root}/changes/actions?source=colors&limit=1").jsonObject
        val item = first.getValue("items").jsonArray.single().jsonObject
        assertEquals("token", item.text("entityType"))
        assertEquals("deleted", item.text("operation"))
        val details = scenario.details(first)
        assertTrue(
            details.getValue("items").jsonArray.any {
                it.jsonObject.text("entityType") == "token" && it.jsonObject.text("operation") == "deleted"
            },
        )
    }

    private suspend fun assertActionPages(
        api: JournalHttpFixture,
        scenario: ColorCreationScenario,
        expected: List<String>,
    ) {
        var cursor: String? = null
        val actual = mutableListOf<String>()
        repeat(expected.size) { index ->
            val suffix = cursor?.let { "&cursor=${URLEncoder.encode(it, "UTF-8")}" }.orEmpty()
            val page = api.get("${scenario.root}/changes/actions?source=colors&limit=1$suffix").jsonObject
            actual += page.action()
            cursor = page["nextCursor"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.content
            assertEquals(index != expected.lastIndex, cursor != null)
        }
        assertEquals(expected, actual)
    }

    @Test
    fun `late values and states revert with creation`() = withJournal { api, seeds, _ ->
        for (kind in listOf("new", "published")) {
            val scenario = ColorCreationScenario(api, seeds.getValue(kind).jsonObject)
            val token = scenario.create()
            val before = scenario.page()
            val action = before.action()
            val detail = scenario.details(before)
            api.call("PATCH", "${scenario.root}/tokens/$token", """{"description":"Creation description"}""")
            assertEquals(action, scenario.page().action())
            scenario.edit(token, "#123456", mode = "light")
            scenario.edit(token, "#654321", mode = "dark", platforms = listOf("ios"))
            val current = scenario.page()
            assertEquals(action, current.action())
            assertEquals(1, current.getValue("items").jsonArray.size)
            assertEquals(
                "1",
                current.getValue("summary").jsonObject.getValue("sources").jsonObject
                    .getValue("colors").jsonPrimitive.content,
            )
            assertEquals(
                current.getValue("summary").jsonObject.getValue("sources"),
                api.get("${scenario.root}/changes/summary").jsonObject.getValue("sources"),
            )
            assertNotEquals(detail.getValue("fingerprint"), scenario.details(current).getValue("fingerprint"))
            val stale = api.request(
                "POST",
                "${scenario.root}/changes/actions/$action/revert",
                scenario.revertBody(before, detail).toString(),
            )
            assertEquals(HttpStatusCode.Conflict, stale.status)
            assertTrue(stale.bodyAsText().contains("JOURNAL_GROUP_STALE"))
            coroutineScope {
                listOf(
                    async { scenario.edit(token, "#778899", mode = "light", platforms = listOf("ios")) },
                    async { scenario.edit(token, "#998877", mode = "dark", platforms = listOf("android")) },
                ).awaitAll()
            }
            assertEquals(action, scenario.page().action())
            val added = api.call(
                "POST",
                "${scenario.colors}/$token/states",
                """{"editRevision":0,"state":"hover","tenants":[{"tenantId":"${scenario.tenant}",
                    "members":[{"name":"text.default.creation-hover","values":${colorValues("#112233")}}]}]}""",
            ).jsonObject.getValue("value").jsonObject.getValue("members").jsonArray
            val hover = added.single {
                it.jsonObject.text("name") == "text.default.creation-hover"
            }.jsonObject.text("tokenId")
            scenario.edit(hover, "#445566")
            val after = scenario.page()
            assertEquals(action, after.action())
            assertEquals(1, after.getValue("items").jsonArray.size)
            val first = scenario.details(after, limit = 1)
            assertEquals(1, first.getValue("items").jsonArray.size)
            assertNotEquals(JsonNull, first.getValue("nextCursor"))
            val body = scenario.revertBody(after, first).toString()
            val key = java.util.UUID.randomUUID().toString()
            val path = "${scenario.root}/changes/actions/$action/revert"
            val reverted = api.request("POST", path, body, idempotencyKey = key)
            assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
            val replay = api.request("POST", path, body, idempotencyKey = key)
            assertEquals(reverted.status, replay.status)
            assertTrue(scenario.page().getValue("items").jsonArray.isEmpty())
            val values = api.get("${scenario.root}/tenants/${scenario.tenant}/token-values?types=color").jsonArray
            assertTrue(values.none { it.jsonObject.text("tokenId") in setOf(token, hover) })
        }
    }

    @Test
    fun `publication freezes creation and later edits remain separate`() = withJournal { api, seeds, _ ->
        val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
        val token = scenario.create()
        scenario.edit(token, "#123456")
        val originalAction = scenario.page().action()
        val version = scenario.publish("2.0.0")
        val published = api.get("${scenario.root}/changes/actions?source=colors&versionId=$version")
        scenario.edit(token, "#654321")
        val firstEdit = scenario.page()
        assertNotEquals(originalAction, firstEdit.action())
        scenario.edit(token, "#ABCDEF", mode = "dark", platforms = listOf("ios"))
        assertEquals(2, scenario.page().getValue("items").jsonArray.size)
        assertEquals(published, api.get("${scenario.root}/changes/actions?source=colors&versionId=$version"))
    }

    @Test
    fun `rename preserves creation by id without claiming neighboring published definitions`() =
        withJournal { api, seeds, postgres ->
            val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
            val group = api.get("${scenario.root}/token-groups?kind=color").jsonArray.single {
                it.jsonObject["code"]?.jsonPrimitive?.content == "text"
            }.jsonObject.text("id")
            scenario.create("neighbor", group)
            scenario.publish("2.0.0")
            val token = scenario.create(group = group)
            val action = scenario.page().action()
            api.call(
                "POST",
                "${scenario.colors}/$token/move",
                """{"editRevision":0,"groupId":"$group","position":0,"name":"renamed"}""",
            )
            scenario.edit(token, "#AABBCC")
            val page = scenario.page()
            val detail = scenario.details(page, action = action)
            assertTrue(detail.toString().contains("text.default.renamed"))
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                connection.prepareStatement(
                    "SELECT entity_id, journal_action_id, creation_action_id FROM entity_edit_states " +
                        "WHERE design_system_version_id=? AND entity_type='token'",
                ).use { statement ->
                    statement.setObject(
                        1,
                        java.util.UUID.fromString(page.getValue("context").jsonObject.text("draftId")),
                    )
                    statement.executeQuery().use { rows ->
                        var own = 0
                        var neighbors = 0
                        while (rows.next()) {
                            val owner = rows.getString("creation_action_id")
                            if (rows.getString("entity_id") == token) {
                                own++
                                assertEquals(action.removePrefix("g_"), owner)
                                assertEquals(owner, rows.getString("journal_action_id"))
                            } else {
                                neighbors++
                                assertEquals(null, owner)
                                assertNotEquals(action.removePrefix("g_"), rows.getString("journal_action_id"))
                            }
                        }
                        assertEquals(1, own)
                        assertTrue(neighbors > 0)
                    }
                }
            }
        }

    @Test
    fun `recreate changes id and mixed saves keep their batch`() = withJournal { api, seeds, _ ->
        val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
        val first = scenario.create()
        scenario.edit(first, "#123456")
        api.call("DELETE", "${scenario.colors}/$first", """{"editRevision":0}""")
        assertTrue(scenario.page().getValue("items").jsonArray.isEmpty())
        val second = scenario.create()
        assertNotEquals(first, second)
        val secondAction = scenario.page().action()
        val third = scenario.create("other")
        val sent = JsonArray(
            listOf(second, third).map { token ->
                JsonObject(
                    mapOf(
                        "tokenId" to JsonPrimitive(token),
                        "platform" to JsonPrimitive("web"),
                        "mode" to JsonPrimitive("light"),
                        "value" to JsonArray(listOf(JsonPrimitive("#FEDCBA"))),
                    ),
                )
            },
        )
        api.call(
            "PUT",
            "${scenario.root}/tenants/${scenario.tenant}/token-values",
            """{"editRevision":0,"values":$sent}""",
        )
        val page = scenario.page()
        assertEquals(3, page.getValue("items").jsonArray.size)
        val oldCreation = scenario.details(page, action = secondAction)
        val refused = api.request(
            "POST",
            "${scenario.root}/changes/actions/$secondAction/revert",
            scenario.revertBody(page, oldCreation).toString(),
        )
        assertEquals(HttpStatusCode.Conflict, refused.status)
        assertTrue(refused.bodyAsText().contains("REVERT_DEPENDENCY_CONFLICT"))
        assertEquals(page, scenario.page())
    }

    @Test
    fun `unregistered definitions keep separate creation and late actions`() = withJournal { api, seeds, postgres ->
        val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
        val token = api.call(
            "POST",
            "${scenario.root}/tokens",
            """{"name":"text.default.legacy","type":"color"}""",
        ).jsonObject.text("id")
        scenario.edit(token, "#123456")
        scenario.edit(token, "#654321", mode = "light", platforms = listOf("ios"))
        assertEquals(3, scenario.page().getValue("items").jsonArray.size)
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.prepareStatement(
                "SELECT creation_action_id FROM entity_edit_states WHERE entity_type='token' AND entity_id=?",
            ).use { statement ->
                statement.setObject(1, java.util.UUID.fromString(token))
                statement.executeQuery().use { rows ->
                    assertTrue(rows.next())
                    assertEquals(null, rows.getString(1))
                }
            }
        }
    }

    @Test
    fun `state of a mixed family stays in one separate action`() = withJournal { api, seeds, _ ->
        val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
        api.call("POST", "${scenario.root}/tokens", """{"name":"text.on-dark.creation","type":"color"}""")
        val token = scenario.create()
        val creation = scenario.page().getValue("items").jsonArray.single {
            it.jsonObject.text("grouped") == "true"
        }.jsonObject.text("actionId")
        val members = listOf("text.default.creation-hover", "text.on-dark.creation-hover").joinToString(",") {
            """{"name":"$it","values":${colorValues("#112233")}}"""
        }
        val added = api.call(
            "POST",
            "${scenario.colors}/$token/states",
            """{"editRevision":0,"state":"hover","tenants":[{"tenantId":"${scenario.tenant}",
                "members":[$members]}]}""",
        ).jsonObject.getValue("value").jsonObject.getValue("members").jsonArray
        val stateIds = added.filter { it.jsonObject.text("name").endsWith("-hover") }
            .map { it.jsonObject.text("tokenId") }.toSet()
        assertEquals(2, stateIds.size)
        val page = scenario.page()
        assertEquals(3, page.getValue("items").jsonArray.size)
        val original = scenario.details(page, action = creation).getValue("items").jsonArray
        assertTrue(original.none { it.jsonObject.text("entityId") in stateIds })
        val stateAction = page.getValue("items").jsonArray.single {
            it.jsonObject.text("grouped") == "true" && it.jsonObject.text("actionId") != creation
        }.jsonObject.text("actionId")
        val details = scenario.details(page, action = stateAction).getValue("items").jsonArray
        assertEquals(
            stateIds,
            details.filter { it.jsonObject.text("entityType") == "token" }
                .map { it.jsonObject.text("entityId") }.toSet(),
        )
        assertTrue(details.any { it.jsonObject.text("entityType") == "token-value" })
    }

    @Test
    fun `failed save rolls back membership and component dependency prevents creation revert`() =
        withJournal(components = true) { api, seeds, postgres ->
            val scenario = ColorCreationScenario(api, seeds.getValue("published").jsonObject)
            val token = scenario.create()
            val before = scenario.page()
            val valuesPath = "${scenario.root}/tenants/${scenario.tenant}/token-values?types=color"
            val beforeValues = api.get(valuesPath)
            database(
                postgres,
                """
                CREATE FUNCTION reject_creation_value() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'}
                BEGIN
                    RAISE EXCEPTION 'injected creation failure' USING ERRCODE = '23514';
                END;
                ${'$'}${'$'};
                CREATE TRIGGER reject_creation_value AFTER INSERT ON token_value_revisions
                    FOR EACH ROW EXECUTE FUNCTION reject_creation_value();
                """.trimIndent(),
            )
            try {
                val failed = api.request(
                    "PUT",
                    "${scenario.colors}/$token/values",
                    """{"editRevision":0,"members":[{"tokenId":"$token",
                        "values":${colorValues("#112233")}}]}""",
                )
                assertTrue(failed.status.value in 400..599, failed.bodyAsText())
                assertEquals(before, scenario.page())
                assertEquals(beforeValues, api.get(valuesPath))
            } finally {
                database(postgres, "DROP TRIGGER reject_creation_value ON token_value_revisions")
            }
            scenario.edit(token, "#112233")
            assertEquals(before.action(), scenario.page().action())
            val definitions = api.get("${scenario.root}/tokens").jsonArray
                .filter { it.jsonObject.text("type") == "color" }.map { it.jsonObject.text("id") }.toSet()
            val property = api.get("${scenario.root}/invariant-property-values").jsonArray.first {
                it.jsonObject["tokenId"]?.jsonPrimitive?.content in definitions
            }.jsonObject
            val propertyPath = "${scenario.root}/invariant-property-values/${property.text("id")}"
            api.call("PATCH", propertyPath, """{"tokenId":"$token","value":null}""")
            val withDependency = scenario.page()
            val detail = scenario.details(withDependency)
            val currentValues = api.get(valuesPath)
            val currentProperty = api.get(propertyPath)
            val refused = api.request(
                "POST",
                "${scenario.root}/changes/actions/${withDependency.action()}/revert",
                scenario.revertBody(withDependency, detail).toString(),
            )
            assertEquals(HttpStatusCode.Conflict, refused.status)
            assertTrue(refused.bodyAsText().contains("REVERT_DEPENDENCY_CONFLICT"))
            assertEquals(withDependency, scenario.page())
            assertEquals(currentValues, api.get(valuesPath))
            assertEquals(currentProperty, api.get(propertyPath))
        }

    private fun database(postgres: IsolatedPostgresDatabase, sql: String) {
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { it.execute(sql) }
        }
    }

    private fun withJournal(
        components: Boolean = false,
        test: suspend (JournalHttpFixture, JsonObject, IsolatedPostgresDatabase) -> Unit,
    ) {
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
                if (components) {
                    startApplication()
                    ComponentSeedFixture.seed(postgres.jdbcUrl, postgres.username, postgres.password)
                }
                val api = JournalHttpFixture(client)
                val seeds = if (components) {
                    val system = api.call(
                        "POST",
                        "/api/design-systems",
                        """{"name":"Dependency","projectName":"dependency"}""",
                    ).jsonObject.text("id")
                    val tenant = api.call(
                        "POST",
                        "/api/design-systems/$system/tenants",
                        """{"name":"Dependency theme"}""",
                    ).jsonObject.text("id")
                    importFixtureCore(postgres)
                    val seed = JsonObject(mapOf("system" to JsonPrimitive(system), "tenant" to JsonPrimitive(tenant)))
                    ColorCreationScenario(api, seed).publish("1.0.0")
                    JsonObject(mapOf("published" to seed))
                } else {
                    api.seed(0)
                }
                test(api, seeds, postgres)
            }
        }
    }
}

private class ColorCreationScenario(private val api: JournalHttpFixture, seed: JsonObject) {
    val root = "/api/design-systems/${seed.text("system")}"
    val tenant = seed.text("tenant")
    val colors = "$root/tenants/$tenant/color-tokens"

    suspend fun create(name: String = "creation", group: String? = null): String = api.call(
        "POST",
        colors,
        """{"editRevision":0,"type":"color","group":"text","name":"$name",
            "groupId":${group?.let(::JsonPrimitive) ?: JsonNull},
            "members":[{"name":"text.default.$name","values":${colorValues("#FFFFFF")}}]}""",
    ).jsonObject.getValue("value").jsonObject.getValue("members").jsonArray.single().jsonObject.text("tokenId")

    suspend fun edit(
        token: String,
        value: String,
        mode: String? = null,
        platforms: List<String> = listOf("web", "ios", "android"),
    ) = api.call(
        "PUT",
        "$colors/$token/values",
        """{"editRevision":0,"members":[{"tokenId":"$token",
            "values":${colorValues(value, mode, platforms)}}]}""",
    )

    suspend fun page(): JsonObject = api.get("$root/changes/actions?source=colors").jsonObject

    suspend fun details(page: JsonObject, limit: Int = 50, action: String = page.action()): JsonObject {
        val snapshot = URLEncoder.encode(page.text("snapshot"), "UTF-8")
        return api.get("$root/changes/actions/$action?snapshot=$snapshot&limit=$limit").jsonObject
    }

    fun revertBody(page: JsonObject, details: JsonObject): JsonObject = JsonObject(
        mapOf(
            "draftId" to page.getValue("context").jsonObject.getValue("draftId"),
            "fingerprint" to details.getValue("fingerprint"),
        ),
    )

    suspend fun publish(version: String): String {
        val cursor = api.get(root).jsonObject.filterKeys { it in setOf("draftId", "draftRevision") }
        return api.call(
            "POST",
            "$root/versions",
            JsonObject(cursor + ("version" to JsonPrimitive(version))).toString(),
        ).jsonObject.text("id")
    }
}

private fun colorValues(
    value: String,
    mode: String? = null,
    platforms: List<String> = listOf("web", "ios", "android"),
): JsonArray = JsonArray(
    platforms.flatMap { platform ->
        (mode?.let(::listOf) ?: listOf("light", "dark")).map { selectedMode ->
            JsonObject(
                mapOf(
                    "platform" to JsonPrimitive(platform),
                    "mode" to JsonPrimitive(selectedMode),
                    "value" to JsonArray(listOf(JsonPrimitive(value))),
                ),
            )
        }
    },
)

private fun JsonObject.action(): String = getValue("items").jsonArray.single().jsonObject.text("actionId")

private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content
