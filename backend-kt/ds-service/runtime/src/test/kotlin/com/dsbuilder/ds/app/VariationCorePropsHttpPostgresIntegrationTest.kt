@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Допустимость вариации по пропсам ядра (change runtime-props-collision-guard): `coreProps` в снимке релиза Core,
 * отказ `422 VARIATION_CORE_PROP_CONFLICT` после записи оси и её значений, проблема отчёта совместимости
 * `CORE_VARIATION_PROP_CONFLICT` и SQL отката.
 */
@Suppress("TooManyFunctions")
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class VariationCorePropsHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var ds: String
    private lateinit var appearance: String

    @Test
    fun `the release snapshot keeps the core props of a component`() = withService {
        prepare()
        val stored = query(
            "SELECT c.core_props::text FROM core_release_components c JOIN core_releases r ON r.id = c.release_id " +
                "WHERE r.version = 'A' AND c.name = 'Button'",
        )
        val props = json.parseToJsonElement(stored).jsonArray.map { it.jsonObject }
        assertEquals(listOf("orientation", "readOnly", "size", "title"), props.map { it.text("name") })
        assertEquals(
            listOf("horizontal", "vertical"),
            props.single { it.text("name") == "orientation" }.strings("values"),
        )
    }

    @Test
    fun `an axis named after a prop that takes no style name is refused and not written`() = withService {
        prepare()
        val refused = addAxis("title", listOf("a", "b"))
        assertEquals(HttpStatusCode.UnprocessableEntity, refused.status, refused.bodyAsText())
        val body = obj(refused)
        assertEquals("VARIATION_CORE_PROP_CONFLICT", body.text("code"))
        val details = body.getValue("details").jsonObject
        assertEquals("title", details.text("coreProp"))
        assertEquals("reserved", details.text("kind"))
        assertEquals("0", query("SELECT count(*) FROM variation_revisions WHERE name = 'title'"))
    }

    @Test
    fun `a value outside the literals of the core prop is refused`() = withService {
        prepare()
        val created = addAxis("orientation", listOf("horizontal"))
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val refused = addValue(obj(created).text("id"), "diagonal")
        assertEquals(HttpStatusCode.UnprocessableEntity, refused.status, refused.bodyAsText())
        val details = obj(refused).getValue("details").jsonObject
        assertEquals("values", details.text("kind"))
        assertEquals(listOf("diagonal"), details.strings("styles"))
        assertEquals(listOf("horizontal", "vertical"), details.strings("allowed"))
        assertEquals("0", query("SELECT count(*) FROM style_revisions WHERE name = 'diagonal'"))
        assertEquals(HttpStatusCode.Created, addValue(obj(created).text("id"), "vertical").status)
    }

    @Test
    fun `a boolean prop takes only a flag axis`() = withService {
        prepare()
        val flag = addAxis("readOnly", listOf("true"))
        assertEquals(HttpStatusCode.Created, flag.status, flag.bodyAsText())
        val refused = addValue(obj(flag).text("id"), "soft")
        assertEquals(HttpStatusCode.UnprocessableEntity, refused.status, refused.bodyAsText())
        assertEquals("boolean", obj(refused).getValue("details").jsonObject.text("kind"))
    }

    @Test
    fun `a string prop and a name without a core prop are free`() = withService {
        prepare()
        assertEquals(HttpStatusCode.Created, addAxis("density", listOf("a", "b")).status)
        val size = query(
            "SELECT axis.id FROM appearance_variations axis JOIN variations v ON v.id = axis.variation_id " +
                "JOIN LATERAL (SELECT name FROM variation_revisions r WHERE r.variation_id = v.id " +
                "ORDER BY r.version_sequence_number DESC LIMIT 1) n ON true WHERE n.name = 'size'",
        )
        assertEquals(HttpStatusCode.Created, addValue(size, "xl").status)
    }

    @Test
    fun `the compatibility report blocks an existing variation the selected release refuses`() = withService {
        fixture()
        // Ось создана, пока выбранный релиз не описывал пропсы ядра: проверки записи не было.
        assertEquals(HttpStatusCode.Created, addAxis("title", listOf("a")).status)
        assertEquals(HttpStatusCode.OK, importRelease("A", BUTTON_RELEASE).status)
        selectRelease("A")
        val report = compatibility()
        assertEquals(3, report.getValue("validatorVersion").jsonPrimitive.int)
        val issue = report.getValue("items").jsonArray.map { it.jsonObject }
            .single { it.text("code") == "CORE_VARIATION_PROP_CONFLICT" }
        assertEquals("blocking", issue.text("severity"))
        assertEquals("title", issue.getValue("location").jsonObject.text("variationName"))
        assertEquals("title", issue.getValue("details").jsonObject.text("coreProp"))
        assertEquals(emptyList(), issue.strings("allowedActions"))
        assertTrue(issue.text("issueId").startsWith("variation:"), issue.toString())
    }

    @Test
    fun `the rollback script drops the core props column`() = withService {
        prepare()
        val script = requireNotNull(
            javaClass.getResourceAsStream("/dsbuilder/ds/db/rollback/runtime-props-collision-guard.sql"),
        ).bufferedReader().use { it.readText() }
        DriverManager.getConnection(service.postgres.jdbcUrl, service.postgres.username, service.postgres.password)
            .use { connection ->
                connection.autoCommit = false
                connection.createStatement().use { it.execute(script) }
                connection.commit()
            }
        assertEquals(
            "0",
            query(
                "SELECT count(*) FROM information_schema.columns " +
                    "WHERE table_name = 'core_release_components' AND column_name = 'core_props'",
            ),
        )
    }

    // ── фикстуры ───────────────────────────────────────────────────────────────────────────────

    private suspend fun fixture() {
        ds = obj(post("/api/design-systems", """{"name":"alpha","projectName":"alpha"}""")).text("id")
        obj(post("/api/design-systems/catalog/components", """{"name":"Button","platform":"compose"}"""))
        importFixtureCore(service.postgres)
        val imported = post(
            "/api/design-systems/$ds/component-config/import",
            """{"platform":"compose","meta":{"name":"fixture","source":"kotlin-test"},"dryRun":false,
               "components":[{"componentName":"button","styleName":"default","config":{"colorSchemeVariationId":"view",
               "invariants":{},"variations":[{"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
               {"id":"size","name":"size","values":[{"name":"a","properties":{}}]}]}}]}""",
        )
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        appearance = query(
            "SELECT appearance_id FROM (SELECT DISTINCT ON (appearance_id) * FROM appearance_revisions " +
                "ORDER BY appearance_id, version_sequence_number DESC) a WHERE NOT deleted AND name = 'default'",
        )
    }

    /** Дизайн-система с выбранным релизом `A`, который описывает пропсы корня `Button`. */
    private suspend fun prepare() {
        fixture()
        assertEquals(HttpStatusCode.OK, importRelease("A", BUTTON_RELEASE).status)
        selectRelease("A")
    }

    private suspend fun addAxis(name: String, values: List<String>) = post(
        "/api/design-systems/$ds/appearances/$appearance/axes",
        """{"name":"$name","values":[${values.joinToString(",") { "\"$it\"" }}]}""",
    )

    private suspend fun addValue(axis: String, name: String) =
        post("/api/design-systems/$ds/appearances/$appearance/axes/$axis/values", """{"name":"$name"}""")

    private suspend fun importRelease(version: String, components: String): HttpResponse =
        post("/api/admin/component-config/import-api-meta", coreReleasePayload(version, components))

    private suspend fun selectRelease(version: String) {
        val release = query("SELECT id FROM core_releases WHERE library_id = 'uikit-compose' AND version = '$version'")
        val draft = query("SELECT id FROM design_system_versions WHERE design_system_id = '$ds' AND status = 'draft'")
        val revision = query("SELECT core_selection_revision FROM design_system_versions WHERE id = '$draft'")
        val selected = put(
            "/api/design-systems/$ds/core-settings/compose",
            """{"channel":"stable","releaseId":"$release","expectedDraftId":"$draft",""" +
                """"expectedCoreSelectionRevision":$revision}""",
        )
        assertEquals(HttpStatusCode.OK, selected.status, selected.bodyAsText())
    }

    private suspend fun compatibility(): JsonObject {
        val response = get("/api/design-systems/$ds/compatibility")
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        return obj(response)
    }

    private suspend fun obj(response: HttpResponse): JsonObject =
        json.parseToJsonElement(response.bodyAsText()).jsonObject

    private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

    private fun JsonObject.strings(name: String): List<String> =
        getValue(name).jsonArray.map { it.jsonPrimitive.content }

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend VariationCorePropsHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { module(configuration(postgres)) }
                service = Service(postgres, this)
                kotlinx.coroutines.runBlocking { body() }
            }
        }
    }

    private suspend fun post(path: String, body: String) = service.builder.client.post(path) {
        actor()
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun put(path: String, body: String) = service.builder.client.put(path) {
        actor()
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun get(path: String) = service.builder.client.get(path) { actor() }

    private fun HttpRequestBuilder.actor() {
        header("X-Actor-Type", "user")
        header("X-User-Id", "integration-admin")
        header("X-Project-Id", "global")
        header("X-System-Admin", "true")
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

    private fun query(sql: String): String = DriverManager.getConnection(
        service.postgres.jdbcUrl,
        service.postgres.username,
        service.postgres.password,
    ).use {
        it.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                rows.next()
                rows.getString(1)
            }
        }
    }

    private companion object {
        /** Релиз, где у `Button` описаны пропсы корня ядра. */
        const val BUTTON_RELEASE = """[{"name":"Button","properties":[],"coreProps":[
            {"name":"title","kind":"other"},{"name":"size","kind":"string"},
            {"name":"orientation","kind":"literals","values":["horizontal","vertical"]},
            {"name":"readOnly","kind":"boolean"}]}]"""
    }
}
