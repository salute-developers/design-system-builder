package com.dsbuilder.ds.app

import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.sql.DriverManager
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Проверяет общий HTTP-сценарий, исходные определения, повтор и полный откат последнего этапа. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ThemeImportHttpPostgresIntegrationTest {
    @Test
    fun `zip import creates final definitions replays result and rolls back invalid theme`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application {
                    partialCatalogModule(configuration(postgres))
                }
                suspend fun upload(
                    bytes: ByteArray,
                    key: String,
                    name: String,
                    role: String = "owner",
                    partLength: String? = null,
                ) =
                    client.post("/api/design-systems/import") {
                        header("X-Actor-Type", "user")
                        header("X-User-Id", "import-user")
                        header("X-Project-Id", "import-project")
                        header("X-Project-Role", role)
                        header("Idempotency-Key", key)
                        if (partLength != null) {
                            header(HttpHeaders.ContentType, "multipart/form-data; boundary=limit-test")
                            val headers = mutableListOf(
                                "--limit-test",
                                "Content-Disposition: form-data; name=\"archive\"; filename=\"theme.zip\"",
                                "Content-Type: application/zip",
                            )
                            if (partLength != "stream") headers += "Content-Length: $partLength"
                            val payload = if (partLength == "stream") "x".repeat(8 * 1024 * 1024 + 2) else "x"
                            setBody((headers + listOf("", payload, "--limit-test--", "")).joinToString("\r\n"))
                        } else {
                            setBody(
                                MultiPartFormDataContent(
                                    formData {
                                        append(
                                            "archive",
                                            bytes,
                                            Headers.build {
                                                append(HttpHeaders.ContentType, "application/zip")
                                                append(HttpHeaders.ContentDisposition, "filename=\"theme.zip\"")
                                            },
                                        )
                                        append("name", name)
                                    },
                                ),
                            )
                        }
                    }
                val wrongType = client.post("/api/design-systems/import") {
                    header("X-Actor-Type", "user")
                    header("X-User-Id", "import-user")
                    header("X-Project-Id", "import-project")
                    header("X-Project-Role", "owner")
                    header(HttpHeaders.ContentType, "application/json")
                    setBody("{}")
                }
                assertEquals(HttpStatusCode.BadRequest, wrongType.status, wrongType.bodyAsText())
                val oversized = upload(byteArrayOf(1), "oversized", "Too big", partLength = "9000000")
                assertEquals(HttpStatusCode.PayloadTooLarge, oversized.status, oversized.bodyAsText())
                val streamed = upload(byteArrayOf(1), "streamed", "Too big", partLength = "stream")
                assertEquals(HttpStatusCode.PayloadTooLarge, streamed.status, streamed.bodyAsText())
                val malformed = upload(byteArrayOf(1), "malformed", "Malformed", partLength = "bad")
                assertEquals(HttpStatusCode.BadRequest, malformed.status, malformed.bodyAsText())
                val bytes = themeImportArchive(false)
                val result = upload(bytes, "one", "Imported")
                val body = result.bodyAsText()
                assertEquals(HttpStatusCode.Created, result.status, body)
                val created = Json.parseToJsonElement(body).jsonObject
                val system = created.getValue("designSystemId").jsonPrimitive.content
                val tenant = created.getValue("tenantId").jsonPrimitive.content
                val createdTenants = created.getValue("tenants").jsonArray.map { it.jsonObject }
                assertEquals(listOf("brand"), createdTenants.map { it.getValue("name").jsonPrimitive.content })
                assertEquals(tenant, createdTenants.single().getValue("id").jsonPrimitive.content)
                val api = JournalHttpFixture(client, "import-project")
                val definitions = api.get("/api/design-systems/$system/tokens").jsonArray
                assertEquals(
                    "gradient",
                    definitions.single {
                        it.jsonObject.getValue("name").jsonPrimitive.content == "surface.default.transparent-card"
                    }.jsonObject.getValue("type").jsonPrimitive.content,
                )
                assertEquals(
                    1,
                    definitions.count {
                        it.jsonObject.getValue("name").jsonPrimitive.content == "custom.space"
                    },
                )
                val importedPrimary = definitions.single {
                    it.jsonObject.getValue("name").jsonPrimitive.content == "text.default.primary"
                }.jsonObject
                assertEquals("Imported primary", importedPrimary.getValue("displayName").jsonPrimitive.content)
                assertEquals("Archive description", importedPrimary.getValue("description").jsonPrimitive.content)
                assertEquals("false", importedPrimary.getValue("enabled").jsonPrimitive.content)
                assertEquals("color", importedPrimary.getValue("type").jsonPrimitive.content)
                val values = api.get("/api/design-systems/$system/tenants/$tenant/token-values").jsonArray
                assertTrue(values.isNotEmpty())
                // Стопы за краем градиентной линии и эллипс Radial импортируются как есть на всех платформах.
                val cardId = definitions.single {
                    it.jsonObject.getValue("name").jsonPrimitive.content == "surface.default.transparent-card"
                }.jsonObject.getValue("id").jsonPrimitive.content
                val card = values.map { it.jsonObject }
                    .filter { it.getValue("tokenId").jsonPrimitive.content == cardId }
                fun cardValue(platform: String) =
                    card.single {
                        it.getValue("platform").jsonPrimitive.content == platform &&
                            it.getValue("mode").jsonPrimitive.content == "dark"
                    }.getValue("value").toString()
                assertTrue("269.94%" in cardValue("web"), cardValue("web"))
                assertTrue("radial-gradient(88.00% 150.00% at 0% 100%" in cardValue("web"), cardValue("web"))
                assertTrue(""""#007D80"""" in cardValue("web") && "rgb(" !in cardValue("web"), cardValue("web"))
                listOf("ios", "android").forEach { assertTrue("[0.1393,2.6994]" in cardValue(it), cardValue(it)) }
                val replay = upload(bytes, "one", "Imported")
                assertEquals(HttpStatusCode.Created, replay.status, replay.bodyAsText())
                assertEquals(body, replay.bodyAsText())
                assertEquals(HttpStatusCode.Conflict, upload(bytes, "one", "Different").status)
                assertEquals(HttpStatusCode.Forbidden, upload(bytes, "viewer", "Denied", "viewer").status)
                val concurrent = coroutineScope {
                    listOf(
                        async { upload(bytes, "concurrent", "Concurrent") },
                        async { upload(bytes, "concurrent", "Concurrent") },
                    ).awaitAll()
                }
                concurrent.forEach { assertEquals(HttpStatusCode.Created, it.status, it.bodyAsText()) }
                assertEquals(1, concurrent.map { it.bodyAsText() }.distinct().size)
                val rejected = upload(themeImportArchive(true), "bad", "Rollback")
                assertEquals(HttpStatusCode.BadRequest, rejected.status, rejected.bodyAsText())
                // Ошибка во второй теме откатывает систему вместе с первой темой; путь указывает папку темы.
                val second = upload(
                    themeImportArchive(true, tenants = listOf("alpha", "beta"), invalidTenant = "beta"),
                    "bad-second",
                    "Rollback second",
                )
                assertEquals(HttpStatusCode.BadRequest, second.status, second.bodyAsText())
                assertTrue("beta/" in second.bodyAsText(), second.bodyAsText())
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { sql ->
                    sql.createStatement().use { query ->
                        query.executeQuery("SELECT count(*) FROM design_systems").use { rows ->
                            rows.next()
                            assertEquals(2, rows.getInt(1))
                        }
                        query.executeQuery(
                            "SELECT count(*) FROM token_revisions WHERE design_system_id='$system' " +
                                "AND name='surface.default.transparent-card' AND type='color'",
                        ).use { rows ->
                            rows.next()
                            assertEquals(0, rows.getInt(1))
                        }
                    }
                }
            }
        }
    }

    private fun configuration(postgres: IsolatedPostgresDatabase) = DsServiceConfiguration(
        0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000, null, true, false, null,
    )
}

internal fun themeImportArchive(
    invalidColor: Boolean,
    primaryEnabled: Boolean = false,
    tenants: List<String> = listOf("brand"),
    invalidTenant: String? = null,
): ByteArray {
    val files = linkedMapOf<String, String>()
    tenants.forEach { tenant ->
        themeImportFiles(tenant, invalidColor && (invalidTenant == null || invalidTenant == tenant), primaryEnabled)
            .forEach { (path, content) -> files["$tenant/$path"] = content }
    }
    return ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()
}

/** Файлы одной папки темы в раскладке `theme fetch`. */
internal fun themeImportFiles(tenant: String, invalidColor: Boolean, primaryEnabled: Boolean): Map<String, String> {
    val meta = """{"name":"$tenant","tokens":[
        {"name":"dark.surface.default.transparent-card","type":"gradient"},
        {"name":"custom.space","type":"spacing"},
        {"name":"dark.custom.color","type":"color"},
        {"name":"dark.text.default.primary","type":"color","displayName":"Imported primary",
         "description":"Archive description","enabled":$primaryEnabled}]}"""
    val gradient = """{"dark.surface.default.transparent-card":[{
        "kind":"linear","locations":[0.1393,2.6994],"colors":["#FFFFFF","#000000"],"angle":90},
        {"kind":"angular","locations":[0,1],"colors":["#FFFFFF","#000000"],
         "centerX":0.5,"centerY":0.5,"startAngle":0,"endAngle":360},
        {"kind":"color","background":"#FFFFFF"}]}"""
    val files = linkedMapOf("meta.json" to meta)
    listOf("web", "ios", "android").forEach { platform ->
        files["$platform/${platform}_gradient.json"] = if (platform == "web") {
            // Эллипс Radial — как в `dark.text.default.accent-gradient` темы sdds_bizcom.
            """{"dark.surface.default.transparent-card":["linear-gradient(90deg, #FFFFFF 13.93%, #000000 269.94%)",
                "radial-gradient(88.00% 150.00% at 0% 100%, #00789999 0%, #197D6100 100%)", "rgb(0, 125, 128)"]}"""
        } else {
            gradient
        }
        files["$platform/${platform}_spacing.json"] = if (platform == "web") {
            """{"custom.space":"1rem"}"""
        } else {
            """{"custom.space":{"value":16}}"""
        }
        val color = if (invalidColor) "not-a-color" else "#FFFFFF"
        files["$platform/${platform}_color.json"] =
            """{"dark.custom.color":"$color","dark.text.default.primary":"#FFFFFF"}"""
    }
    return files
}
