@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Перенос дизайн-системы архивом в раскладке `theme fetch` на PostgreSQL: экспорт → импорт новой системой →
 * повторный экспорт совпадает; импорт выбранных тем в существующую систему с созданием токенов и `409` на занятое имя.
 */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class DesignSystemTransferHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = false }

    @Test
    fun `exported archive imports as a new design system and exports back the same`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = Api(client)
                val system = api.create(
                    "/api/design-systems",
                    OWNER,
                    """{"name":"transfer","projectName":"transfer"}""",
                )
                val light = api.create("/api/design-systems/$system/tenants", EDITOR, """{"name":"Light"}""")
                api.create("/api/design-systems/$system/tenants", EDITOR, """{"name":"Dark","profile":"sber"}""")
                val palette = "/api/design-systems/$system/tenants/$light/palette"

                // Тема отличается от профиля: своя группа с привязкой токена, правка ступени, ссылка на палитру и своё
                // значение iOS.
                val initial = api.read(palette).jsonObject
                var revision = initial.getValue("editRevision").jsonPrimitive.int
                val token = initial.getValue("tokens").jsonArray.first().jsonObject.text("tokenId")
                val group = api.write("POST", "$palette/groups", """{"label":"Бренд","editRevision":$revision}""")
                revision = group.getValue("editRevision").jsonPrimitive.int
                val brand = group.getValue("value").jsonObject.text("id")
                revision = api.write(
                    "PUT",
                    "$palette/token-groups/$token",
                    """{"groupId":"$brand","editRevision":$revision}""",
                ).getValue("editRevision").jsonPrimitive.int
                val accent = initial.getValue("groups").jsonArray.single { it.text("systemKey") == "accent" }.text("id")
                revision = api.write(
                    "PATCH",
                    "$palette/groups/$accent/ramps/general/green/steps/300",
                    """{"value":"#a3d9c5","editRevision":$revision}""",
                ).getValue("editRevision").jsonPrimitive.int
                val web = """{"tokenId":"$token","platform":"web","mode":"light","value":["[general.green.500]"]}"""
                val ios = """{"tokenId":"$token","platform":"ios","mode":"light","value":[{"kind":"color","background":"#ABCDEF"}]}"""
                api.write(
                    "PUT",
                    "/api/design-systems/$system/tenants/$light/token-values",
                    """{"editRevision":$revision,"values":[$web,$ios]}""",
                )
                val journal = api.read("/api/design-systems/$system/changes").jsonArray.size

                val exported = api.call("GET", "/api/design-systems/$system/export", VIEWER)
                assertEquals(HttpStatusCode.OK, exported.status, exported.bodyAsText())
                val disposition = exported.headers[HttpHeaders.ContentDisposition].orEmpty()
                assertTrue("filename*=UTF-8''transfer.zip" in disposition, disposition)
                assertEquals(
                    journal,
                    api.read("/api/design-systems/$system/changes").jsonArray.size,
                    "экспорт не пишет",
                )
                val archive = unzip(exported.bodyAsBytes())
                assertTrue("palette.json" in archive, archive.keys.toString())
                assertEquals(
                    setOf("light", "dark"),
                    archive.keys.filter { '/' in it }.map { it.substringBefore('/') }.toSet(),
                )
                val lightDetails = json.parseToJsonElement(archive.getValue("light/tenant.json")).jsonObject
                val stored = lightDetails.getValue("stored").jsonObject.getValue("web").jsonObject
                assertTrue(stored.values.any { it.toString().contains("[general.green.500]") }, stored.toString())
                assertTrue(
                    lightDetails.getValue(
                        "palette",
                    ).jsonObject.getValue("groups").jsonArray.any { it.text("label") == "Бренд" },
                )
                assertFalse(
                    archive.getValue("light/web/web_color.json").contains("[general."),
                    "файл значений, как у theme fetch, хранит раскрытые HEX",
                )

                val imported = api.upload(
                    "/api/design-systems/import",
                    OWNER,
                    exported.bodyAsBytes(),
                    "transfer copy.zip",
                )
                assertEquals(HttpStatusCode.Created, imported.status, imported.bodyAsText())
                val created = api.body(imported).jsonObject
                assertEquals("transfer copy", created.text("name"))
                assertEquals(listOf("Dark", "Light"), created.getValue("tenants").jsonArray.map { it.text("name") })
                val copy = created.text("designSystemId")
                val copiedLight = created.getValue("tenants").jsonArray.single { it.text("name") == "Light" }.text("id")
                val again = api.call("GET", "/api/design-systems/$copy/export", VIEWER)
                assertEquals(HttpStatusCode.OK, again.status, again.bodyAsText())
                assertSameArchive(archive, unzip(again.bodyAsBytes()))
                assertEquals(
                    comparablePalette(api.read(palette).jsonObject),
                    comparablePalette(api.read("/api/design-systems/$copy/tenants/$copiedLight/palette").jsonObject),
                )

                // Одна тема: одна папка и имя файла `<система>-<тема>.zip`.
                val single = api.call("GET", "/api/design-systems/$system/export?tenantId=$light", VIEWER)
                assertEquals(HttpStatusCode.OK, single.status, single.bodyAsText())
                assertTrue("transfer-Light.zip" in single.headers[HttpHeaders.ContentDisposition].orEmpty())
                assertEquals(
                    setOf("light"),
                    unzip(single.bodyAsBytes()).keys.filter {
                        '/' in it
                    }.map { it.substringBefore('/') }.toSet(),
                )
                assertEquals(
                    HttpStatusCode.NotFound,
                    api.call("GET", "/api/design-systems/$system/export?tenantId=${UUID.randomUUID()}", VIEWER).status,
                )
                val empty = api.create("/api/design-systems", OWNER, """{"name":"empty","projectName":"empty"}""")
                val noThemes = api.call("GET", "/api/design-systems/$empty/export", VIEWER)
                assertEquals(HttpStatusCode.Conflict, noThemes.status)
                assertEquals("DESIGN_SYSTEM_HAS_NO_THEMES", api.body(noThemes).text("code"))
            }
        }
    }

    @Test
    fun `selected tenants import into an existing design system`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = Api(client)
                val target = api.create("/api/design-systems", OWNER, """{"name":"target","projectName":"target"}""")
                val existing = api.create("/api/design-systems/$target/tenants", EDITOR, """{"name":"Existing"}""")
                val before = api.values(target, existing)
                val bytes = themeImportArchive(false, tenants = listOf("alpha", "beta"))
                val path = "/api/design-systems/$target/tenants/import"

                assertEquals(HttpStatusCode.Forbidden, api.upload(path, VIEWER, bytes, tenants = """["beta"]""").status)
                assertEquals(
                    HttpStatusCode.NotFound,
                    api.upload(path, Actor("project-b", "owner"), bytes, tenants = """["beta"]""").status,
                )
                assertEquals(
                    HttpStatusCode.BadRequest,
                    api.upload(path, EDITOR, bytes, tenants = """["gamma"]""").status,
                )
                assertEquals(HttpStatusCode.BadRequest, api.upload(path, EDITOR, bytes, tenants = "[]").status)

                val first = api.upload(path, EDITOR, bytes, tenants = """["beta"]""", key = "beta-1")
                assertEquals(HttpStatusCode.Created, first.status, first.bodyAsText())
                assertEquals(
                    listOf("beta"),
                    api.body(first).jsonObject.getValue("tenants").jsonArray.map { it.text("name") },
                )
                val repeated = api.upload(path, EDITOR, bytes, tenants = """["beta"]""", key = "beta-1")
                assertEquals(HttpStatusCode.Created, repeated.status, repeated.bodyAsText())
                assertEquals(first.bodyAsText(), repeated.bodyAsText())
                assertEquals(
                    HttpStatusCode.Conflict,
                    api.upload(
                        path,
                        EDITOR,
                        themeImportArchive(false, tenants = listOf("beta")),
                        key = "beta-1",
                    ).status,
                    "тот же ключ с другим архивом",
                )
                val conflict = api.upload(path, EDITOR, bytes, tenants = """["Beta"]""")
                assertEquals(HttpStatusCode.Conflict, conflict.status, conflict.bodyAsText())
                val error = api.body(conflict).jsonObject
                assertEquals("TENANT_NAME_CONFLICT", error.text("code"))
                assertEquals(
                    listOf("beta"),
                    error.getValue("details").jsonObject.getValue("names").jsonArray.map {
                        it.jsonPrimitive.content
                    },
                )
                assertEquals(
                    setOf("Existing", "beta"),
                    api.read("/api/design-systems/$target/tenants").jsonArray.map { it.text("name") }.toSet(),
                )

                // Новые токены архива созданы, старая тема получила для цветового начальные значения, её прежние
                // значения не изменились.
                val tokens = api.read(
                    "/api/design-systems/$target/tokens",
                ).jsonArray.associate { it.text("name") to it.jsonObject }
                assertTrue("custom.space" in tokens && "custom.color" in tokens, tokens.keys.toString())
                val after = api.values(target, existing)
                assertTrue(
                    after.containsAll(before),
                    "старые хранимые значения старой темы не меняются: ${(before - after).take(3)}",
                )
                val customColor = tokens.getValue("custom.color").text("id")
                assertTrue(
                    after.any { it.text("tokenId") == customColor },
                    "новый цветовой токен получил значения в старой теме",
                )
                assertTrue(after.none { it.text("tokenId") == tokens.getValue("custom.space").text("id") })

                // Выбор тем в другом порядке — тот же запрос повтора.
                val other = api.create("/api/design-systems", OWNER, """{"name":"other","projectName":"other"}""")
                val otherPath = "/api/design-systems/$other/tenants/import"
                val both = api.upload(otherPath, EDITOR, bytes, tenants = """["beta","alpha"]""", key = "both")
                assertEquals(HttpStatusCode.Created, both.status, both.bodyAsText())
                assertEquals(
                    listOf("alpha", "beta"),
                    api.body(both).jsonObject.getValue("tenants").jsonArray.map { it.text("name") },
                )
                val reordered = api.upload(otherPath, EDITOR, bytes, tenants = """["alpha","beta"]""", key = "both")
                assertEquals(both.bodyAsText(), reordered.bodyAsText())

                // Токен другого типа — отказ без записи; пара color/gradient совместима, тип семейства пересчитывается.
                val wrongType = archiveOf(
                    "gamma/meta.json" to """{"name":"gamma","tokens":[{"name":"custom.space","type":"color"}]}""",
                    "gamma/web/web_color.json" to """{"custom.space":"#FFFFFF"}""",
                )
                assertEquals(HttpStatusCode.BadRequest, api.upload(path, EDITOR, wrongType).status)
                val primary = tokens.getValue("text.default.primary")
                assertEquals("color", primary.text("type"))
                val gradient = archiveOf(
                    "delta/meta.json" to """{"name":"delta","tokens":[{"name":"dark.text.default.primary","type":"gradient"}]}""",
                    "delta/web/web_gradient.json" to """{"dark.text.default.primary":["linear-gradient(90deg, #FFFFFF 0%, #000000 100%)"]}""",
                )
                val accepted = api.upload(path, EDITOR, gradient)
                assertEquals(HttpStatusCode.Created, accepted.status, accepted.bodyAsText())
                val retyped = api.read("/api/design-systems/$target/tokens").jsonArray.single {
                    it.text("name") == "text.default.primary"
                }
                assertEquals("gradient", retyped.text("type"))

                val oversized = api.upload(path, EDITOR, ByteArray(8 * 1024 * 1024 + 1))
                assertEquals(HttpStatusCode.PayloadTooLarge, oversized.status, oversized.bodyAsText())
            }
        }
    }

    @Test
    fun `edited file value wins over stored reference and unknown steps are rejected`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                val api = Api(client)
                val meta = """{"name":"edited","tokens":[{"name":"dark.text.default.primary","type":"color"}]}"""
                fun archive(web: String, stored: String) = archiveOf(
                    "edited/meta.json" to meta,
                    "edited/web/web_color.json" to """{"dark.text.default.primary":"$web"}""",
                    "edited/tenant.json" to """{"stored":{"web":{"dark.text.default.primary":["$stored"]}}}""",
                )
                val response = api.upload(
                    "/api/design-systems/import",
                    OWNER,
                    archive("#123456", "[general.green.500]"),
                    "edited.zip",
                )
                assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
                val created = api.body(response).jsonObject
                val system = created.text("designSystemId")
                val token = api.read("/api/design-systems/$system/tokens").jsonArray
                    .single { it.text("name") == "text.default.primary" }.text("id")
                val value = api.read(
                    "/api/design-systems/$system/tenants/${created.text("tenantId")}/token-values",
                ).jsonArray
                    .map { it.jsonObject }
                    .single { it.text("tokenId") == token && it.text("platform") == "web" && it.text("mode") == "dark" }
                assertEquals(JsonArray(listOf(JsonPrimitive("#123456"))), value.getValue("value"), value.toString())
                assertEquals(null, value["paletteRef"], "файл правили после экспорта — ссылка не применяется")

                val unknown = api.upload(
                    "/api/design-systems/import",
                    OWNER,
                    archiveOf(
                        "bad/meta.json" to meta,
                        "bad/web/web_color.json" to """{"dark.text.default.primary":"[general.green.999]"}""",
                    ),
                    "unknown-step.zip",
                )
                assertEquals(HttpStatusCode.BadRequest, unknown.status, unknown.bodyAsText())
                assertEquals("bad/web/web_color.json", api.body(unknown).jsonObject.getValue("details").text("path"))
                val unknownStored = api.upload(
                    "/api/design-systems/import",
                    OWNER,
                    archive("#123456", "[general.green.999]"),
                    "unknown-stored.zip",
                )
                assertEquals(HttpStatusCode.BadRequest, unknownStored.status, unknownStored.bodyAsText())
                assertEquals("edited/tenant.json", api.body(unknownStored).jsonObject.getValue("details").text("path"))
            }
        }
    }

    /** Повторный экспорт совпадает с исходным по правилам обратимости: без технических полей определений. */
    private fun assertSameArchive(expected: Map<String, String>, actual: Map<String, String>) {
        fun byTenant(
            files: Map<String, String>,
        ) = files.filterKeys { '/' in it }.entries.groupBy({ it.key.substringBefore('/') }) {
            it.key.substringAfter('/') to it.value
        }.mapValues { it.value.toMap() }
        val source = byTenant(expected)
        val copy = byTenant(actual)
        assertEquals(source.keys, copy.keys)
        source.forEach { (tenant, files) ->
            val other = copy.getValue(tenant)
            assertEquals(
                json.parseToJsonElement(files.getValue("tenant.json")),
                json.parseToJsonElement(other.getValue("tenant.json")),
                tenant,
            )
            assertEquals(
                definitions(files.getValue("meta.json")),
                definitions(other.getValue("meta.json")).filterKeys {
                    it in definitions(files.getValue("meta.json"))
                },
                tenant,
            )
            files.filterKeys { it != "meta.json" && it != "tenant.json" }.forEach { (path, content) ->
                val original = json.parseToJsonElement(content).jsonObject
                val repeated = json.parseToJsonElement(other.getValue(path)).jsonObject
                assertEquals(original, JsonObject(repeated.filterKeys { it in original }), "$tenant/$path")
            }
        }
    }

    private fun definitions(meta: String): Map<String, JsonObject> =
        json.parseToJsonElement(meta).jsonObject.getValue("tokens").jsonArray.associate { token ->
            val item = token.jsonObject
            item.text("name").removePrefix("dark.").removePrefix("light.") to
                JsonObject(item.filterKeys { it in setOf("type", "displayName", "description", "enabled") })
        }

    private fun unzip(bytes: ByteArray): Map<String, String> = buildMap {
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                put(entry.name, zip.readBytes().decodeToString())
            }
        }
    }

    private fun archiveOf(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, value) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
    }.toByteArray()

    private inner class Api(private val client: HttpClient) {
        suspend fun call(method: String, path: String, actor: Actor, body: String? = null): HttpResponse =
            client.request(path) {
                this.method = HttpMethod.parse(method)
                trusted(actor)
                body?.let {
                    contentType(ContentType.Application.Json)
                    setBody(it)
                }
            }

        suspend fun upload(
            path: String,
            actor: Actor,
            bytes: ByteArray,
            fileName: String = "archive.zip",
            tenants: String? = null,
            key: String? = null,
        ): HttpResponse = client.request(path) {
            method = HttpMethod.Post
            trusted(actor)
            key?.let { header("Idempotency-Key", it) }
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "archive",
                            bytes,
                            Headers.build {
                                append(HttpHeaders.ContentType, "application/zip")
                                append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                            },
                        )
                        tenants?.let { append("tenants", it) }
                    },
                ),
            )
        }

        suspend fun body(response: HttpResponse): JsonElement = json.parseToJsonElement(response.bodyAsText())

        suspend fun read(path: String): JsonElement {
            val response = call("GET", path, VIEWER)
            assertEquals(HttpStatusCode.OK, response.status, "$path: ${response.bodyAsText()}")
            return body(response)
        }

        suspend fun create(path: String, actor: Actor, body: String): String {
            val response = call("POST", path, actor, body)
            assertEquals(HttpStatusCode.Created, response.status, "$path: ${response.bodyAsText()}")
            return body(response).text("id")
        }

        suspend fun write(method: String, path: String, body: String): JsonObject {
            val response = call(method, path, EDITOR, body)
            assertEquals(true, response.status.value in 200..299, "$method $path: ${response.bodyAsText()}")
            return body(response).jsonObject
        }

        /** Хранимые значения темы: тип семейства после импорта может смениться, а с ним и опубликованная форма. */
        suspend fun values(designSystemId: String, tenantId: String): Set<JsonObject> =
            read("/api/design-systems/$designSystemId/tenants/$tenantId/token-values").jsonArray.map { item ->
                val value = item.jsonObject
                val stored = value["sourceValue"] ?: value.getValue("value")
                JsonObject(value - setOf("editRevision", "updatedAt", "sourceValue") + ("value" to stored))
            }.toSet()
    }

    private data class Actor(val projectId: String, val role: String)

    private fun comparablePalette(palette: JsonObject): JsonObject {
        val labels = palette.getValue("groups").jsonArray.associate { it.text("id") to it.text("label") }
        val groups = palette.getValue("groups").jsonArray.map { JsonObject(it.jsonObject - "id") }
        val tokens = palette.getValue("tokens").jsonArray.map { token ->
            val item = token.jsonObject
            JsonObject(
                item - "tokenId" + ("groupId" to JsonPrimitive(labels[item["groupId"]?.jsonPrimitive?.content])),
            )
        }
        return JsonObject(
            mapOf(
                "groups" to JsonArray(groups),
                "tokens" to JsonArray(tokens.sortedBy { it.toString() }),
                "template" to palette.getValue("template"),
                "offBrand" to palette.getValue("offBrand"),
            ),
        )
    }

    private fun configuration(postgres: IsolatedPostgresDatabase) = DsServiceConfiguration(
        port = 0,
        databaseUrl = postgres.jdbcUrl,
        databaseUser = postgres.username,
        databasePassword = postgres.password,
        databasePoolSize = 4,
        databaseConnectionTimeoutMs = 5_000,
        authorizationPolicyPath = null,
        runFlyway = true,
        adoptExistingSchema = false,
        expectedSchemaFingerprint = null,
    )

    private fun HttpRequestBuilder.trusted(actor: Actor) {
        header("X-Project-Id", actor.projectId)
        header("X-System-Admin", "false")
        header("X-User-Id", "integration-user")
        header("X-Project-Role", actor.role)
        header("X-Actor-Type", "user")
    }

    private fun JsonElement.text(name: String) = jsonObject.getValue(name).jsonPrimitive.content

    private companion object {
        val OWNER = Actor("project-a", "owner")
        val EDITOR = Actor("project-a", "editor")
        val VIEWER = Actor("project-a", "viewer")
    }
}
