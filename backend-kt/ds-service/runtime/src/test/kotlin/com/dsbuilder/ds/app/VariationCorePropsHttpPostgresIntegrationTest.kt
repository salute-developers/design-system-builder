@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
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
import kotlinx.serialization.json.JsonNull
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
 * отказ `422 VARIATION_CORE_PROP_CONFLICT` после записи оси и её значений (в каталоге, в оформлении и импортом,
 * в том числе пробным), проблема отчёта совместимости `CORE_VARIATION_PROP_CONFLICT` и SQL отката.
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
        val axis = obj(addAxis("title", listOf("a"))).text("id")
        assertEquals(HttpStatusCode.OK, importRelease("A", BUTTON_RELEASE).status)
        selectRelease("A")
        val report = compatibility()
        assertEquals(4, report.getValue("validatorVersion").jsonPrimitive.int)
        // Вариация есть в оформлении: проблема называет оформление, каталожная проблема не дублируется.
        val issue = report.getValue("items").jsonArray.map { it.jsonObject }
            .single { it.text("code") == "CORE_VARIATION_PROP_CONFLICT" }
        assertEquals("blocking", issue.text("severity"))
        val location = issue.getValue("location").jsonObject
        val variation = variationOf(axis)
        assertEquals(appearance, location.text("appearanceId"))
        assertEquals("default", location.text("appearanceName"))
        assertEquals(variation, location.text("variationId"))
        assertEquals("title", location.text("variationName"))
        assertEquals("title", issue.getValue("details").jsonObject.text("coreProp"))
        assertEquals(emptyList(), issue.strings("allowedActions"))
        assertEquals("appearance:$appearance:variation:$variation:CORE_VARIATION_PROP_CONFLICT", issue.text("issueId"))
    }

    @Test
    fun `the compatibility report names the appearance that renamed a variation to a refused name`() = withService {
        fixture()
        val axis = obj(addAxis("density", listOf("a"))).text("id")
        val renamed = patch("/api/design-systems/$ds/appearance-variations/$axis", """{"displayName":"title"}""")
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())
        assertEquals(HttpStatusCode.OK, importRelease("A", BUTTON_RELEASE).status)
        selectRelease("A")
        val issue = compatibility().getValue("items").jsonArray.map { it.jsonObject }
            .single { it.text("code") == "CORE_VARIATION_PROP_CONFLICT" }
        val location = issue.getValue("location").jsonObject
        assertEquals(appearance, location.text("appearanceId"))
        assertEquals(variationOf(axis), location.text("variationId"))
        assertEquals("title", location.text("variationName"))
        assertEquals("title", issue.getValue("details").jsonObject.text("variation"))
        assertTrue(issue.text("issueId").startsWith("appearance:$appearance:variation:"), issue.toString())
    }

    @Test
    fun `a refused variation outside appearances is reported without an appearance`() = withService {
        fixture()
        val variation = createVariation("title")
        assertEquals(HttpStatusCode.OK, importRelease("A", BUTTON_RELEASE).status)
        selectRelease("A")
        val issue = compatibility().getValue("items").jsonArray.map { it.jsonObject }
            .single { it.text("code") == "CORE_VARIATION_PROP_CONFLICT" }
        val location = issue.getValue("location").jsonObject
        assertEquals(JsonNull, location["appearanceId"] ?: JsonNull)
        assertEquals(variation, location.text("variationId"))
        assertEquals("title", location.text("variationName"))
        assertEquals("variation:$variation:CORE_VARIATION_PROP_CONFLICT", issue.text("issueId"))
    }

    // ── имена оформления ────────────────────────────────────────────────────────────────────────

    @Test
    fun `renaming a variation in an appearance to a refused name is refused and not written`() = withService {
        prepare()
        val axis = obj(addAxis("density", listOf("a", "b"))).text("id")
        val refused = patch("/api/design-systems/$ds/appearance-variations/$axis", """{"displayName":"title"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, refused.status, refused.bodyAsText())
        val body = obj(refused)
        assertEquals("VARIATION_CORE_PROP_CONFLICT", body.text("code"))
        val details = body.getValue("details").jsonObject
        assertEquals("title", details.text("coreProp"))
        assertEquals("title", details.text("variation"))
        assertEquals(appearance, details.text("appearanceId"))
        assertEquals("0", query("SELECT count(*) FROM appearance_variation_revisions WHERE display_name = 'title'"))
        val allowed = patch("/api/design-systems/$ds/appearance-variations/$axis", """{"displayName":"spacing"}""")
        assertEquals(HttpStatusCode.OK, allowed.status, allowed.bodyAsText())
    }

    @Test
    fun `renaming a value in an appearance outside the literals of the core prop is refused`() = withService {
        prepare()
        val axis = obj(addAxis("orientation", listOf("horizontal"))).text("id")
        val value = query("SELECT id FROM appearance_variation_values WHERE appearance_variation_id = '$axis'")
        val refused =
            patch("/api/design-systems/$ds/appearance-variation-values/$value", """{"displayName":"diagonal"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, refused.status, refused.bodyAsText())
        val details = obj(refused).getValue("details").jsonObject
        assertEquals("values", details.text("kind"))
        assertEquals(listOf("diagonal"), details.strings("styles"))
        assertEquals(listOf("horizontal", "vertical"), details.strings("allowed"))
        assertEquals(appearance, details.text("appearanceId"))
        assertEquals(
            "0",
            query("SELECT count(*) FROM appearance_variation_value_revisions WHERE display_name = 'diagonal'"),
        )
        val allowed =
            patch("/api/design-systems/$ds/appearance-variation-values/$value", """{"displayName":"vertical"}""")
        assertEquals(HttpStatusCode.OK, allowed.status, allowed.bodyAsText())
    }

    @Test
    fun `a configuration import that adds an existing variation with a refused name to an appearance is refused`() =
        withService {
            fixture()
            // Вариация каталога создана, пока выбранный релиз не описывал пропсы ядра, и не входит в оформление.
            createVariation("title")
            assertEquals(HttpStatusCode.OK, importRelease("A", BUTTON_RELEASE).status)
            selectRelease("A")
            val axes = "SELECT count(*) FROM appearance_variation_revisions"
            val before = query(axes)
            val refused = importConfig(dryRun = false, extraVariation = "title")
            assertEquals(HttpStatusCode.UnprocessableEntity, refused.status, refused.bodyAsText())
            val body = obj(refused)
            assertEquals("VARIATION_CORE_PROP_CONFLICT", body.text("code"))
            assertEquals(appearance, body.getValue("details").jsonObject.text("appearanceId"))
            assertEquals(before, query(axes))
        }

    @Test
    fun `a dry run of a configuration import runs the same check as the import`() = withService {
        prepare()
        val variations = "SELECT count(*) FROM variation_revisions"
        val before = query(variations)
        val dryRun = importConfig(dryRun = true, extraVariation = "title")
        assertEquals(HttpStatusCode.UnprocessableEntity, dryRun.status, dryRun.bodyAsText())
        assertEquals("VARIATION_CORE_PROP_CONFLICT", obj(dryRun).text("code"))
        val applied = importConfig(dryRun = false, extraVariation = "title")
        assertEquals(HttpStatusCode.UnprocessableEntity, applied.status, applied.bodyAsText())
        assertEquals(obj(dryRun).getValue("details"), obj(applied).getValue("details"))
        assertEquals(before, query(variations))
        assertEquals(HttpStatusCode.OK, importConfig(dryRun = true, extraVariation = "density").status)
    }

    @Test
    fun `the rollback script keeps the core props column`() = withService {
        prepare()
        val stored = "SELECT c.core_props::text FROM core_release_components c " +
            "JOIN core_releases r ON r.id = c.release_id WHERE r.version = 'A' AND c.name = 'Button'"
        val before = query(stored)
        val script = requireNotNull(
            javaClass.getResourceAsStream("/dsbuilder/ds/db/rollback/runtime-props-collision-guard.sql"),
        ).bufferedReader().use { it.readText() }
        DriverManager.getConnection(service.postgres.jdbcUrl, service.postgres.username, service.postgres.password)
            .use { connection ->
                connection.autoCommit = false
                connection.createStatement().use { it.execute(script) }
                connection.commit()
            }
        // Запись V35 остаётся в истории Flyway: колонку удалять нельзя, скрипт её и данные не трогает.
        assertEquals(
            "1",
            query(
                "SELECT count(*) FROM information_schema.columns " +
                    "WHERE table_name = 'core_release_components' AND column_name = 'core_props'",
            ),
        )
        assertEquals(before, query(stored))
        assertEquals(HttpStatusCode.UnprocessableEntity, addAxis("title", listOf("a")).status)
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

    /** Вариация каталога `Button` без оформления; возвращает её ID. */
    private suspend fun createVariation(name: String): String {
        val component = query("SELECT component_id FROM appearances WHERE id = '$appearance'")
        val created = post("/api/design-systems/$ds/variations", """{"componentId":"$component","name":"$name"}""")
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        return obj(created).text("id")
    }

    /** Вариация каталога оси оформления [axis]. */
    private fun variationOf(axis: String): String =
        query("SELECT variation_id FROM appearance_variations WHERE id = '$axis'")

    /** Импорт конфигурации оформления `default` с вариациями фикстуры и вариацией [extraVariation]. */
    private suspend fun importConfig(dryRun: Boolean, extraVariation: String) = post(
        "/api/design-systems/$ds/component-config/import",
        """{"platform":"compose","meta":{"name":"fixture","source":"kotlin-test"},"dryRun":$dryRun,
           "components":[{"componentName":"button","styleName":"default","config":{"colorSchemeVariationId":"view",
           "invariants":{},"variations":[{"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
           {"id":"size","name":"size","values":[{"name":"a","properties":{}}]},
           {"id":"$extraVariation","name":"$extraVariation","values":[{"name":"a","properties":{}}]}]}}]}""",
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
                application { partialCatalogModule(configuration(postgres)) }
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

    private suspend fun patch(path: String, body: String) = service.builder.client.patch(path) {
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
