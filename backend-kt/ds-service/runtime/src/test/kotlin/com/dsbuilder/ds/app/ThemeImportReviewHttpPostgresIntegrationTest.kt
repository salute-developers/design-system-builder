package com.dsbuilder.ds.app

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Регрессии review: прежние color-сиды, канонические градиенты и понятная диагностика импорта. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ThemeImportReviewHttpPostgresIntegrationTest {
    @Test
    fun `new themes retain all 864 historical color values in a legacy catalog`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val historical = Json.parseToJsonElement(
                    requireNotNull(
                        javaClass.getResourceAsStream("/v15-gradient-fixture.json"),
                    ).bufferedReader().use { it.readText() },
                ).jsonObject
                val definitions = historical.getValue("definitions").jsonArray.filter {
                    it.jsonObject.text("type") == "color"
                }
                val names = definitions.map { it.jsonObject.text("name") }.toSet()
                assertEquals(144, names.size)
                val expected = historical.getValue("values").jsonArray.map { it.jsonObject }
                    .filter { it.text("name") in names }
                assertEquals(864, expected.size)
                val files = mutableMapOf("meta.json" to """{"name":"legacy","tokens":${JsonArray(definitions)}}""")
                listOf("web", "ios", "android").forEach { files["$it/${it}_color.json"] = "{}" }
                val response = upload(client, archive(files))
                assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
                val created = Json.parseToJsonElement(response.bodyAsText()).jsonObject
                val system = created.text("designSystemId")
                val api = JournalHttpFixture(client, "review-project")
                val tokens = api.get("/api/design-systems/$system/tokens").jsonArray
                    .associate { it.jsonObject.text("name") to it.jsonObject.text("id") }
                val second = api.call("POST", "/api/design-systems/$system/tenants", """{"name":"Second"}""")
                    .jsonObject.text("id")
                for (tenant in listOf(created.text("tenantId"), second)) {
                    val actual = api.get("/api/design-systems/$system/tenants/$tenant/token-values").jsonArray
                        .map { it.jsonObject }.associateBy {
                            Triple(it.text("tokenId"), it.text("platform"), it.text("mode"))
                        }
                    expected.forEach { row ->
                        val key = Triple(tokens.getValue(row.text("name")), row.text("platform"), row.text("mode"))
                        assertEquals(row.getValue("value"), actual.getValue(key).getValue("value"), "$tenant: $key")
                    }
                }
            }
        }
    }

    @Test
    fun `single gradient layers match arrays and rejected color reports original source`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = JournalHttpFixture(client, "review-project")
                val results = listOf(false, true).map { single ->
                    val response = upload(client, archive(gradientFiles(single)))
                    assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
                    val created = Json.parseToJsonElement(response.bodyAsText()).jsonObject
                    val system = created.text("designSystemId")
                    val token = api.get("/api/design-systems/$system/tokens").jsonArray.single {
                        it.jsonObject.text("name") == "review.paint"
                    }.jsonObject.text("id")
                    api.get("/api/design-systems/$system/tenants/${created.text("tenantId")}/token-values").jsonArray
                        .map { it.jsonObject }.filter { it.text("tokenId") == token && it.text("mode") == "dark" }
                        .associate { it.text("platform") to it.getValue("value") }
                }
                assertEquals(3, results.first().size)
                assertEquals(results.first(), results.last())
                val files = mutableMapOf(
                    "meta.json" to
                        """{"name":"bad","tokens":[{"name":"dark.review.paint","type":"color"}]}""",
                )
                listOf("web", "ios", "android").forEach { platform ->
                    files["$platform/${platform}_color.json"] = """{"dark.review.paint":"#XYZ"}"""
                }
                val rejected = upload(client, archive(files))
                assertEquals(HttpStatusCode.BadRequest, rejected.status)
                val error = Json.parseToJsonElement(rejected.bodyAsText()).jsonObject
                assertEquals("theme/web/web_color.json", error.getValue("details").jsonObject.text("path"))
                assertEquals("dark.review.paint", error.getValue("details").jsonObject.text("token"))
                assertTrue(error.text("message").contains("theme/web/web_color.json: dark.review.paint"))
                assertEquals(2, api.get("/api/design-systems").jsonArray.size)
            }
        }
    }

    private fun gradientFiles(single: Boolean): Map<String, String> {
        val web = "\"linear-gradient(90deg, #FFFFFF 0%, #000000 100%)\""
        val native = """{"kind":"linear","locations":[0,1],"colors":["#FFFFFF","#000000"],"angle":90}"""
        return buildMap {
            put(
                "meta.json",
                """{"name":"gradient-$single","tokens":[{"name":"dark.review.paint","type":"gradient"}]}""",
            )
            listOf("web", "ios", "android").forEach { platform ->
                val layer = if (platform == "web") web else native
                val value = if (single) layer else "[$layer]"
                put("$platform/${platform}_gradient.json", """{"dark.review.paint":$value}""")
            }
        }
    }

    private suspend fun upload(client: HttpClient, bytes: ByteArray) = client.post("/api/design-systems/import") {
        header("X-Actor-Type", "user")
        header("X-User-Id", "review-user")
        header("X-Project-Id", "review-project")
        header("X-Project-Role", "owner")
        header("Idempotency-Key", UUID.randomUUID().toString())
        setBody(
            MultiPartFormDataContent(
                formData {
                    append(
                        "archive",
                        bytes,
                        Headers.build {
                            append(HttpHeaders.ContentType, "application/zip")
                            // Без поля имени система называется по имени файла архива: у каждого импорта своё.
                            append(HttpHeaders.ContentDisposition, "filename=\"theme-${UUID.randomUUID()}.zip\"")
                        },
                    )
                },
            ),
        )
    }

    private fun archive(files: Map<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            // Раскладка `theme fetch`: файлы темы лежат в её папке.
            files.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry("theme/$name"))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    private fun configuration(postgres: IsolatedPostgresDatabase) = DsServiceConfiguration(
        0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000, null, true, false, null,
    )
}
