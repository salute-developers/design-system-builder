package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.domain.TokenValueShape
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Минимальные обезличенные формы обоих исходных ZIP проходят создание, чтение и повторную запись темы. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class CanonicalTokenValuesHttpPostgresIntegrationTest {
    @Test
    fun `import shapes are stored with creation baselines and read consistently on all routes`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication(postgres) {
                application { partialCatalogModule(configuration(postgres)) }
                val api = JournalHttpFixture(client, "canonical-project")
                val system = api.call(
                    "POST",
                    "/api/design-systems",
                    """{"name":"Canonical","projectName":"canonical"}""",
                ).text("id")
                val root = "/api/design-systems/$system"
                val examples = examples()
                val inputs = examples.mapIndexed { index, example ->
                    val token = api.call(
                        "POST",
                        "$root/tokens",
                        """{"name":"imported-$index","type":${example.getValue("type")}}""",
                    ).text("id")
                    buildJsonObject {
                        put("tokenId", JsonPrimitive(token))
                        put("platform", example.getValue("platform"))
                        put("mode", JsonNull)
                        put("value", example.getValue("value"))
                    }
                }
                val tenant = api.call(
                    "POST",
                    "$root/tenants",
                    """{"name":"Imported","values":${JsonArray(inputs)}}""",
                ).text("id")
                val path = "$root/tenants/$tenant/token-values"
                val ids = inputs.map(::key).toSet()
                val selected = api.get(path).jsonArray.filter { key(it) in ids }
                assertEquals(inputs.size, selected.size)
                for (input in inputs) {
                    val item = selected.single { key(it) == key(input) }
                    val expected = TokenValueShape.canonical(input.getValue("value"))
                    assertEquals(expected, item.jsonObject["value"])
                    assertIs<JsonArray>(item.jsonObject["value"], "CLI читает value как список")
                    assertEquals(expected, api.get("$root/token-values/${item.text("id")}").jsonObject["value"])
                    val byToken = api.get("$root/tokens/${input.text("tokenId")}/values?tenantId=$tenant").jsonArray
                    assertEquals(expected, byToken.single { it.text("id") == item.text("id") }.jsonObject["value"])
                    assertStored(postgres, item.text("id"), expected)
                }
                suspend fun save(array: Boolean): JsonObject {
                    val current = api.get(path).jsonArray.associateBy(::key)
                    val body = buildJsonObject {
                        put("editRevision", api.get("$root/tenants/$tenant").jsonObject.getValue("editRevision"))
                        put(
                            "values",
                            JsonArray(
                                inputs.map { input ->
                                    JsonObject(
                                        input + mapOf(
                                            "value" to if (array) {
                                                requireNotNull(TokenValueShape.canonical(input["value"]))
                                            } else {
                                                input.getValue("value")
                                            },
                                            "baseRevision" to current.getValue(key(input))
                                                .jsonObject.getValue("editRevision"),
                                        ),
                                    )
                                },
                            ),
                        )
                    }
                    return api.call("PUT", path, body.toString()).jsonObject
                }
                save(false)
                save(true)
                assertTrue(api.get("$root/changes").jsonArray.none { it.text("entityType") == "token-value" })
                val forbidden = api.request("PUT", path, """{"editRevision":0,"values":[]}""", role = "viewer")
                assertEquals(HttpStatusCode.Forbidden, forbidden.status)
                val foreign = api.request("GET", path, project = "other-project")
                assertEquals(HttpStatusCode.NotFound, foreign.status)

                // Общие POST/PATCH тоже не возвращают одиночную форму в БД.
                val token = inputs.first {
                    it.text("platform") == "web" && it["value"] == JsonPrimitive("120px")
                }.text("tokenId")
                val created = api.call(
                    "POST",
                    "$root/token-values",
                    """{"tokenId":"$token","tenantId":"$tenant","platform":"ios","value":{"value":120}}""",
                )
                assertEquals(Json.parseToJsonElement("""[{"value":120}]"""), created.jsonObject["value"])
                val patched = api.call(
                    "PATCH",
                    "$root/token-values/${created.text("id")}",
                    """{"value":{"value":124}}""",
                )
                assertEquals(Json.parseToJsonElement("""[{"value":124}]"""), patched.jsonObject["value"])
                val stale = api.request(
                    "PUT",
                    path,
                    """{"editRevision":0,"values":[{"tokenId":"$token","platform":"ios","mode":null,""" +
                        """"baseRevision":0,"value":{"value":128}}]}""",
                )
                assertEquals(HttpStatusCode.OK, stale.status, stale.bodyAsText())
                val metadata = requireNotNull(stale.headers["X-DS-Mutation-Metadata"])
                assertTrue(
                    Json.parseToJsonElement(metadata).jsonArray.any {
                        it.jsonObject.getValue("warnings").jsonArray.isNotEmpty()
                    },
                    metadata,
                )
            }
        }
    }

    private fun assertStored(postgres: IsolatedPostgresDatabase, id: String, expected: JsonElement?) {
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { sql ->
            listOf("token_value_revisions", "token_value_creation_baselines").forEach { table ->
                sql.createStatement().use { statement ->
                    statement.executeQuery("SELECT value::text FROM $table WHERE token_value_id='$id'").use { rows ->
                        assertTrue(rows.next(), table)
                        assertEquals(expected, Json.parseToJsonElement(rows.getString(1)), table)
                    }
                }
            }
        }
    }

    private fun examples() = requireNotNull(javaClass.getResourceAsStream("/imported-token-value-examples.json"))
        .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonArray.map(JsonElement::jsonObject) }

    private fun configuration(postgres: IsolatedPostgresDatabase) = DsServiceConfiguration(
        0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000, null, true, false, null,
    )

    private fun key(value: JsonElement) = listOf("tokenId", "platform", "mode").joinToString(":") {
        value.jsonObject[it]?.jsonPrimitive?.content.orEmpty()
    }

    private fun JsonElement.text(name: String) = jsonObject.getValue(name).jsonPrimitive.content
}
