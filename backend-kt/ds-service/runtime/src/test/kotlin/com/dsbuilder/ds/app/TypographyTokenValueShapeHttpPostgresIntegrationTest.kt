package com.dsbuilder.ds.app

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Форма значения типографики в общих `POST` и `PATCH /token-values` на PostgreSQL: строка отклоняется без изменения
 * значения и ревизии, объект хранится массивом из одного объекта, изменение без `value` и значения других типов
 * правилом не проверяются.
 */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class TypographyTokenValueShapeHttpPostgresIntegrationTest {
    @Test
    fun `typography values keep the array shape on generic token value writes`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = JournalHttpFixture(client, "typography-shape-project")
                val system = api.call(
                    "POST",
                    "/api/design-systems",
                    """{"name":"Typography shape","projectName":"typography-shape"}""",
                ).text("id")
                val root = "/api/design-systems/$system"
                val typography = api.call(
                    "POST",
                    "$root/tokens",
                    """{"name":"qa-typography-shape","type":"typography"}""",
                ).text("id")
                val spacing = api.call(
                    "POST",
                    "$root/tokens",
                    """{"name":"qa-spacing-shape","type":"spacing"}""",
                ).text("id")
                val corrupt = """[{\"fontSize\":\"1rem\"}]"""
                val tenant = api.call(
                    "POST",
                    "$root/tenants",
                    """{"name":"Main","values":[""" +
                        """{"tokenId":"$typography","platform":"web","mode":null,""" +
                        """"value":[{"fontSize":"1.125rem","lineHeight":"1.375rem"}]},""" +
                        """{"tokenId":"$typography","platform":"android","mode":null,"value":"$corrupt"}]}""",
                ).text("id")
                val values = api.get("$root/tenants/$tenant/token-values").jsonArray
                fun idOf(platform: String) = values.single {
                    it.text("tokenId") == typography && it.text("platform") == platform
                }.text("id")
                val web = "$root/token-values/${idOf("web")}"

                // PATCH строковым JSON отклоняется, значение и ревизия остаются прежними.
                val before = api.get(web)
                val rejected = api.request("PATCH", web, """{"value":"[{\"fontSize\":\"1.125rem\"}]"}""")
                assertEquals(HttpStatusCode.BadRequest, rejected.status, rejected.bodyAsText())
                val error = Json.parseToJsonElement(rejected.bodyAsText()).jsonObject
                assertEquals("INVALID_TOKEN_VALUE", error.text("code"))
                assertEquals("$typography:web", error.getValue("details").text("address"))
                val after = api.get(web)
                assertEquals(before.jsonObject["value"], after.jsonObject["value"])
                assertEquals(before.jsonObject["editRevision"], after.jsonObject["editRevision"])

                // PATCH объектом хранится массивом из одного объекта.
                val patched = api.call("PATCH", web, """{"value":{"fontSize":"1.25rem"}}""")
                assertEquals(json("""[{"fontSize":"1.25rem"}]"""), patched.jsonObject["value"])
                assertEquals(json("""[{"fontSize":"1.25rem"}]"""), api.get(web).jsonObject["value"])

                // PATCH только paletteId не проверяет уже сохранённое значение.
                val android = "$root/token-values/${idOf("android")}"
                val paletteId = anyPaletteId(postgres)
                val paletteOnly = api.request("PATCH", android, """{"paletteId":"$paletteId"}""")
                assertEquals(HttpStatusCode.OK, paletteOnly.status, paletteOnly.bodyAsText())
                assertEquals(paletteId, Json.parseToJsonElement(paletteOnly.bodyAsText()).text("paletteId"))

                // POST строкой отклоняется, массив из одного объекта сохраняется без изменения формы.
                val ios = """{"tokenId":"$typography","tenantId":"$tenant","platform":"ios","value":"""
                val created = api.request("POST", "$root/token-values", """$ios"[{\"size\":18}]"}""")
                assertEquals(HttpStatusCode.BadRequest, created.status, created.bodyAsText())
                assertEquals("INVALID_TOKEN_VALUE", Json.parseToJsonElement(created.bodyAsText()).text("code"))
                val stored = api.call("POST", "$root/token-values", """$ios[{"size":18,"weight":"bold"}]}""")
                assertEquals(json("""[{"size":18,"weight":"bold"}]"""), stored.jsonObject["value"])

                // Строковое значение токена другого типа правило типографики не отклоняет.
                val spacingValue = api.call(
                    "POST",
                    "$root/token-values",
                    """{"tokenId":"$spacing","tenantId":"$tenant","platform":"web","value":"8px"}""",
                )
                assertEquals(json("""["8px"]"""), spacingValue.jsonObject["value"])
            }
        }
    }

    private fun anyPaletteId(postgres: IsolatedPostgresDatabase): String =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { sql ->
            sql.createStatement().use { statement ->
                statement.executeQuery("SELECT id FROM palette ORDER BY id LIMIT 1").use { rows ->
                    check(rows.next()) { "palette is empty" }
                    rows.getString(1)
                }
            }
        }

    private fun json(value: String): JsonElement = Json.parseToJsonElement(value)

    private fun configuration(postgres: IsolatedPostgresDatabase) = DsServiceConfiguration(
        0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000, null, true, false, null,
    )

    private fun JsonElement.text(name: String) = (this as JsonObject).getValue(name).jsonPrimitive.content
}
