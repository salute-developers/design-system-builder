package com.dsbuilder.ds.app

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Расчёт и отмена выбора журнала на мигрированной PostgreSQL: связанные изменения, пути, отказы и повтор. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalSelectionRevertPostgresIntegrationTest {
    @Test
    fun `created color token is reverted together with its later value edits`() = withJournal { api ->
        val fixture = api.seed(0).getValue("new").jsonObject
        val root = "/api/design-systems/${fixture.string("system")}"
        val tenant = fixture.string("tenant")
        val tokenId = createColorToken(api, root, tenant)
        val creation = actions(api, root, "colors").single().jsonObject.string("actionId")
        val edited = api.get("$root/tenants/$tenant/token-values?types=color").jsonArray.filter {
            it.jsonObject.string("tokenId") == tokenId && it.jsonObject.string("mode") == "light"
        }
        edited.forEach {
            api.call(
                "PATCH",
                "$root/token-values/${it.jsonObject.string("id")}",
                """{"value":["#123456"]}""",
            )
        }
        val before = api.get("$root/changes/actions").jsonObject
        assertEquals(4, actions(api, root, "colors").size)

        val plan = preview(api, root, ids(creation))
        assertEquals(JsonNull, plan.getValue("blockedReason"))
        assertEquals(1, plan.getValue("selectedCount").jsonPrimitive.content.toInt())
        assertEquals(3, plan.getValue("related").jsonArray.size)
        // Расчёт откатывается целиком: журнал и значения те же.
        assertEquals(before, api.get("$root/changes/actions").jsonObject)

        commit(api, root, ids(creation), plan)
        assertTrue(actions(api, root, "colors").isEmpty())
        assertTrue(
            api.get("$root/tenants/$tenant/token-values?types=color").jsonArray.none {
                it.jsonObject.string("tokenId") == tokenId
            },
        )
        assertEquals("tenant", actions(api, root, null).single().jsonObject.string("entityType"))
    }

    @Test
    fun `created typography style is reverted together with a later edit of another action`() = withJournal { api ->
        for ((_, seed) in api.seed(0)) {
            val root = "/api/design-systems/${seed.jsonObject.string("system")}"
            val tenant = seed.jsonObject.string("tenant")
            val styles = "$root/tenants/$tenant/typography-styles"
            val created = api.call("POST", styles, """{"group":"header","size":"selection"}""").jsonObject
            val creation = actions(api, root, "typography").single().jsonObject.string("actionId")
            val tokenId = created.getValue("tokenIds").jsonArray.first().jsonPrimitive.content
            api.call("PATCH", "$styles/$tokenId", """{"platform":"ios","size":31}""")
            assertTrue(actions(api, root, "typography").size > 1)

            val plan = preview(api, root, ids(creation))
            assertEquals(JsonNull, plan.getValue("blockedReason"))
            assertTrue(plan.getValue("related").jsonArray.isNotEmpty())
            commit(api, root, ids(creation), plan)
            assertTrue(actions(api, root, "typography").isEmpty())
        }
    }

    @Test
    fun `created token is reverted together with a component property that references it`() {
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
                startApplication()
                ComponentSeedFixture.seed(postgres.jdbcUrl, postgres.username, postgres.password)
                val api = JournalHttpFixture(client)
                val system = api.call(
                    "POST",
                    "/api/design-systems",
                    """{"name":"Selection","projectName":"selection"}""",
                )
                    .jsonObject.string("id")
                val root = "/api/design-systems/$system"
                val tenant = api.call("POST", "$root/tenants", """{"name":"Selection theme"}""").jsonObject.string("id")
                importFixtureCore(postgres)
                val cursor = api.get(root).jsonObject.filterKeys { it in setOf("draftId", "draftRevision") }
                api.call(
                    "POST",
                    "$root/versions",
                    JsonObject(cursor + ("version" to JsonPrimitive("1.0.0"))).toString(),
                )

                val token = createColorToken(api, root, tenant, "referenced")
                val creation = actions(api, root, "colors").single().jsonObject.string("actionId")
                val definitions = api.get("$root/tokens").jsonArray
                    .filter { it.jsonObject.string("type") == "color" }.map { it.jsonObject.string("id") }.toSet()
                val property = api.get("$root/invariant-property-values").jsonArray.first {
                    it.jsonObject["tokenId"]?.jsonPrimitive?.content in definitions - token
                }.jsonObject
                val propertyPath = "$root/invariant-property-values/${property.string("id")}"
                api.call("PATCH", propertyPath, """{"tokenId":"$token","value":null}""")

                val plan = preview(api, root, ids(creation))
                assertEquals(JsonNull, plan.getValue("blockedReason"))
                assertTrue(
                    plan.getValue("related").jsonArray.any {
                        it.jsonObject.string("entityType") == "invariant-property-value"
                    },
                    plan.toString(),
                )
                commit(api, root, ids(creation), plan)
                assertEquals(property.getValue("tokenId"), api.get(propertyPath).jsonObject.getValue("tokenId"))
                assertTrue(api.get("$root/tokens").jsonArray.none { it.jsonObject.string("id") == token })
            }
        }
    }

    @Test
    fun `one typography parameter keeps the other and both revert the value`() = withJournal { api ->
        val seed = api.seed(0).getValue("published").jsonObject
        val root = "/api/design-systems/${seed.string("system")}"
        val tenant = seed.string("tenant")
        val value = api.get("$root/tenants/$tenant/token-values?types=typography").jsonArray
            .first { it.jsonObject["platform"]?.jsonPrimitive?.content == "web" }.jsonObject
        val original = value.getValue("value")
        api.call(
            "PATCH",
            "$root/token-values/${value.string("id")}",
            JsonObject(mapOf("value" to editTypography(original))).toString(),
        )
        val parameters = actions(api, root, null)
        assertEquals(2, parameters.size)
        val first = parameters.first().jsonObject
        val plan = preview(api, root, ids(first.string("actionId")))
        assertTrue(plan.getValue("related").jsonArray.isEmpty())
        commit(api, root, ids(first.string("actionId")), plan)
        val remaining = actions(api, root, null).single().jsonObject
        assertEquals(parameters.last().jsonObject.string("actionId"), remaining.string("actionId"))

        val all = filter(null)
        commit(api, root, all, preview(api, root, all))
        assertTrue(actions(api, root, null).isEmpty())
        val restored = api.get("$root/token-values/${value.string("id")}").jsonObject.getValue("value")
        assertEquals(original, restored)
    }

    @Test
    fun `created theme with one selected parameter shows the other parameter of its value`() = withJournal { api ->
        val fixture = api.seed(0).getValue("new").jsonObject
        val root = "/api/design-systems/${fixture.string("system")}"
        val tenant = fixture.string("tenant")
        val value = api.get("$root/tenants/$tenant/token-values?types=typography").jsonArray
            .first { it.jsonObject["platform"]?.jsonPrimitive?.content == "web" }.jsonObject
        api.call(
            "PATCH",
            "$root/token-values/${value.string("id")}",
            JsonObject(mapOf("value" to editTypography(value.getValue("value")))).toString(),
        )
        val all = actions(api, root, null)
        val creation = all.first { it.jsonObject.string("entityType") == "tenant" }.jsonObject.string("actionId")
        val parameters = all.map { it.jsonObject }.filter { it.string("entityId") == value.string("id") }
        assertEquals(2, parameters.size, all.toString())

        val selection = ids(creation, parameters.first().string("actionId"))
        val plan = preview(api, root, selection)
        val related = plan.getValue("related").jsonArray.map { it.jsonObject.string("actionId") }
        // Отмена темы удаляет значение целиком, поэтому второй параметр виден до подтверждения.
        assertTrue(parameters.last().string("actionId") in related, plan.toString())
        commit(api, root, selection, plan)
        assertTrue(actions(api, root, null).isEmpty())
    }

    @Test
    fun `select all by source keeps excluded and other sources`() = withJournal { api ->
        val fixture = api.seed(0).getValue("new").jsonObject
        val root = "/api/design-systems/${fixture.string("system")}"
        val tenant = fixture.string("tenant")
        createColorToken(api, root, tenant, "keep-one")
        createColorToken(api, root, tenant, "drop-one")
        val colors = actions(api, root, "colors").map { it.jsonObject }
        assertEquals(2, colors.size)
        val kept = colors.first { it.toString().contains("keep-one") }.string("actionId")
        val selection = filter("colors", listOf(kept, "s_token_${UUID.randomUUID()}_"))
        val plan = preview(api, root, selection)
        assertEquals(1, plan.getValue("selectedCount").jsonPrimitive.content.toInt())
        commit(api, root, selection, plan)
        assertEquals(listOf(kept), actions(api, root, "colors").map { it.jsonObject.string("actionId") })
        assertEquals(2, actions(api, root, null).size)
    }

    @Test
    fun `stale confirmation, changed composition and repeated keys are refused`() = withJournal { api ->
        val fixture = api.seed(0).getValue("new").jsonObject
        val root = "/api/design-systems/${fixture.string("system")}"
        val tenant = fixture.string("tenant")
        createColorToken(api, root, tenant, "stale-one")
        val action = actions(api, root, "colors").single().jsonObject.string("actionId")
        val plan = preview(api, root, ids(action))

        val wrong = api.request("POST", "$root/changes/revert-selection", body(api, root, ids(action), "x".repeat(10)))
        assertEquals(HttpStatusCode.Conflict, wrong.status)
        assertTrue(wrong.bodyAsText().contains("REVERT_SELECTION_STALE"))

        val unknown = api.request("POST", "$root/changes/revert-selection/preview", body(api, root, ids("s_token_x_")))
        assertEquals(HttpStatusCode.Conflict, unknown.status)
        assertTrue(unknown.bodyAsText().contains("DRAFT_CHANGED"))

        val key = UUID.randomUUID().toString()
        val confirmed = body(api, root, ids(action), plan.string("fingerprint"), plan.getValue("draftRevision"))
        createColorToken(api, root, tenant, "stale-two")
        val stale = api.request("POST", "$root/changes/revert-selection", confirmed, idempotencyKey = key)
        assertEquals(HttpStatusCode.Conflict, stale.status)
        assertTrue(stale.bodyAsText().contains("DRAFT_CHANGED"))

        val fresh = preview(api, root, ids(action))
        val request = body(api, root, ids(action), fresh.string("fingerprint"), fresh.getValue("draftRevision"))
        assertEquals(
            HttpStatusCode.OK,
            api.request("POST", "$root/changes/revert-selection", request, idempotencyKey = key).status,
        )
        assertEquals(
            HttpStatusCode.OK,
            api.request("POST", "$root/changes/revert-selection", request, idempotencyKey = key).status,
        )
        val other = body(api, root, filter("colors"), fresh.string("fingerprint"), fresh.getValue("draftRevision"))
        val reused = api.request("POST", "$root/changes/revert-selection", other, idempotencyKey = key)
        assertEquals(HttpStatusCode.Conflict, reused.status)
        assertEquals(1, actions(api, root, "colors").size)
    }

    @Test
    fun `invalid bodies and read only access are rejected before the draft is read`() = withJournal { api ->
        val fixture = api.seed(0).getValue("new").jsonObject
        val root = "/api/design-systems/${fixture.string("system")}"
        val preview = "$root/changes/revert-selection/preview"
        val draft = api.get(root).jsonObject
        fun raw(
            selection: String,
        ) = """{"draftId":${draft.getValue("draftId")},"draftRevision":0,"selection":$selection}"""
        for (selection in listOf(
            """{"mode":"ids","actionIds":[]}""",
            """{"mode":"ids","actionIds":["a","a"]}""",
            """{"mode":"other"}""",
        )) {
            assertEquals(HttpStatusCode.BadRequest, api.request("POST", preview, raw(selection)).status, selection)
        }
        val unknownSource = api.request("POST", preview, raw("""{"mode":"filter","source":"nowhere"}"""))
        // Коды invalid_<поле> публикуются ошибкой поля, как у отмены раздела.
        assertEquals(HttpStatusCode.BadRequest, unknownSource.status)
        assertTrue(unknownSource.bodyAsText().contains("\"source\""))
        val tooMany = JsonArray(List(201) { JsonPrimitive("s_$it") })
        assertEquals(
            HttpStatusCode.BadRequest,
            api.request("POST", preview, raw("""{"mode":"ids","actionIds":$tooMany}""")).status,
        )
        val viewer = api.request("POST", preview, raw("""{"mode":"filter"}"""), role = "viewer")
        assertEquals(HttpStatusCode.Forbidden, viewer.status)
        val huge = "x".repeat(2 * 1024 * 1024 + 1)
        assertEquals(HttpStatusCode.BadRequest, api.request("POST", preview, huge).status)
    }

    private fun withJournal(block: suspend (JournalHttpFixture) -> Unit) {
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
                block(JournalHttpFixture(client))
            }
        }
    }

    private suspend fun createColorToken(
        api: JournalHttpFixture,
        root: String,
        tenant: String,
        name: String = "selection-new",
    ): String {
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
        val member = JsonObject(mapOf("name" to JsonPrimitive("text.default.$name"), "values" to JsonArray(values)))
        val request = JsonObject(
            mapOf(
                "editRevision" to api.get("$root/tenants/$tenant").jsonObject.getValue("editRevision"),
                "type" to JsonPrimitive("color"),
                "group" to JsonPrimitive("text"),
                "name" to JsonPrimitive(name),
                "members" to JsonArray(listOf(member)),
            ),
        )
        return api.call("POST", "$root/tenants/$tenant/color-tokens", request.toString()).jsonObject
            .getValue("value").jsonObject.getValue("members").jsonArray.single().jsonObject.string("tokenId")
    }

    private suspend fun actions(api: JournalHttpFixture, root: String, source: String?): JsonArray =
        api.get("$root/changes/actions" + (source?.let { "?source=$it" } ?: "")).jsonObject
            .getValue("items").jsonArray

    private suspend fun preview(api: JournalHttpFixture, root: String, selection: JsonObject): JsonObject =
        api.call("POST", "$root/changes/revert-selection/preview", body(api, root, selection)).jsonObject

    private suspend fun commit(api: JournalHttpFixture, root: String, selection: JsonObject, plan: JsonObject) {
        val request = body(api, root, selection, plan.string("fingerprint"), plan.getValue("draftRevision"))
        api.call("POST", "$root/changes/revert-selection", request)
    }

    private suspend fun body(
        api: JournalHttpFixture,
        root: String,
        selection: JsonObject,
        fingerprint: String? = null,
        revision: JsonElement? = null,
    ): String {
        val draft = api.get(root).jsonObject
        return JsonObject(
            mapOf(
                "draftId" to draft.getValue("draftId"),
                "draftRevision" to (revision ?: draft.getValue("draftRevision")),
                "selection" to selection,
            ) + listOfNotNull(fingerprint?.let { "fingerprint" to JsonPrimitive(it) }),
        ).toString()
    }

    private fun ids(vararg actionIds: String) = JsonObject(
        mapOf("mode" to JsonPrimitive("ids"), "actionIds" to JsonArray(actionIds.map(::JsonPrimitive))),
    )

    private fun filter(source: String?, excluded: List<String> = emptyList()) = JsonObject(
        mapOf(
            "mode" to JsonPrimitive("filter"),
            "source" to (source?.let(::JsonPrimitive) ?: JsonNull),
            "excludedActionIds" to JsonArray(excluded.map(::JsonPrimitive)),
        ),
    )

    private fun editTypography(value: JsonElement): JsonElement = when (value) {
        is JsonArray -> JsonArray(listOf(editTypography(value.single())))
        is JsonObject -> JsonObject(
            value + mapOf("fontSize" to JsonPrimitive("31px"), "lineHeight" to JsonPrimitive("41px")),
        )
        is JsonPrimitive -> JsonPrimitive(editTypography(Json.parseToJsonElement(value.content)).toString())
        else -> error("Unknown typography value")
    }
}

private fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content
