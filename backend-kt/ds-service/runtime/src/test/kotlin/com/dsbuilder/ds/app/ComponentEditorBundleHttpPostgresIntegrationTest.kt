@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * `GET /api/design-systems/{id}/components/{componentId}/editor-bundle`: каждое поле совпадает
 * с ответом существующего маршрута, ограниченным компонентом, его свойствами и дизайн-системой.
 */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ComponentEditorBundleHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a web bundle equals the existing routes filtered to the component`() = withService {
        val fixture = fixture()
        val bundle = bundle(fixture.alpha, fixture.webButton, "web")

        assertBundleMatchesRoutes(bundle, fixture.alpha, fixture.webButton, "web")
        assertEquals(2, bundle.list("properties").size)
        assertEquals(2, bundle.list("platformParams").size)
        assertEquals(1, bundle.list("propertyVariations").size)
        assertEquals(1, bundle.list("appearances").size)
        assertTrue(bundle.list("styles").isNotEmpty())
        assertEquals("Button", bundle.getValue("webAdapter").jsonObject.string("name"))
        assertEquals(1, bundle.list("dependencies").size)
        // Icon привязан к alpha и web; Other привязан только к beta, Badge другой платформы.
        assertEquals(listOf(fixture.webIcon), bundle.list("dependencyComponents").map { it.string("id") })
    }

    @Test
    fun `a compose bundle exports compose with property variations and no web adapter`() = withService {
        val fixture = fixture()
        val bundle = bundle(fixture.alpha, fixture.composeButton, "compose")

        assertBundleMatchesRoutes(bundle, fixture.alpha, fixture.composeButton, "compose")
        assertEquals(JsonNull, bundle.getValue("webAdapter"))
        assertEquals(1, bundle.list("propertyVariations").size)
        assertEquals(1, bundle.list("platformParams").size)
        val exported = bundle.getValue("export").jsonObject.getValue("components").jsonArray
        assertEquals(listOf("button"), exported.map { it.jsonObject.string("componentName") })
        assertEquals(listOf(fixture.composeBadge), bundle.list("dependencyComponents").map { it.string("id") })
    }

    @Test
    fun `a common Compose PR state is visible only in the Compose bundle of a multiplatform system`() = withService {
        val fixture = fixture()
        val original = query(
            "SELECT selection.release_id FROM design_system_version_core_releases selection " +
                "JOIN design_system_versions version ON version.id = selection.version_id " +
                "WHERE version.design_system_id = '${fixture.alpha}' AND version.status = 'draft' " +
                "AND selection.platform = 'compose'",
        )
        val release = query(
            "INSERT INTO core_releases(library_id, platform, version, normalized_meta, provenance, " +
                "channel, pull_request_number) " +
                "VALUES ('fixture:compose', 'compose', '0.1.0-pr.42', '[]', 'migration-snapshot', 'dev', 42) " +
                "RETURNING id",
        )
        query(
            "INSERT INTO core_release_components SELECT '$release', component_id, name, description, core_props " +
                "FROM core_release_components WHERE release_id = '$original' RETURNING component_id",
        )
        query(
            "UPDATE design_system_version_core_releases SET release_id = '$release' " +
                "WHERE release_id = '$original' RETURNING version_id",
        )
        val state = query("INSERT INTO states(name, preview_only) VALUES ('pr-focus', true) RETURNING id")
        query(
            "INSERT INTO core_release_states(release_id, state_id, name) " +
                "VALUES ('$release', '$state', 'pr-focus') RETURNING state_id",
        )
        assertTrue(
            bundle(fixture.alpha, fixture.composeButton, "compose").list("states").any { it.string("id") == state },
        )
        assertTrue(bundle(fixture.alpha, fixture.webButton, "web").list("states").none { it.string("id") == state })
    }

    @Test
    fun `the bundle lists the states the component sees and the state support of its properties`() = withService {
        val fixture = fixture()
        val button = fixture.composeButton
        val badge = fixture.composeBadge
        query("INSERT INTO states (component_id, name) VALUES ('$button', 'dragging-over') RETURNING id")
        query("INSERT INTO states (component_id, name) VALUES ('$button', 'disabled') RETURNING id")
        query("INSERT INTO states (component_id, name) VALUES ('$badge', 'collapsed') RETURNING id")
        val padding = query("SELECT id FROM properties WHERE component_id = '$button' AND name = 'padding'")
        val hovered = query("SELECT id FROM states WHERE component_id IS NULL AND name = 'hovered'")
        query("UPDATE properties SET state_combinations = false WHERE id = '$padding' RETURNING id")
        query("INSERT INTO property_supported_states VALUES ('$padding', '$hovered') RETURNING state_id")
        importFixtureCore(service.postgres)

        val bundle = bundle(fixture.alpha, button, "compose")
        val states = bundle.list("states")
        val own = states.filter { it.string("componentId").isNotEmpty() }.map { it.string("name") }
        assertEquals(listOf("dragging-over"), own)
        assertEquals(1, states.count { it.string("name") == "disabled" })
        assertTrue(states.none { it.string("name") == "collapsed" })

        val support = bundle.list("properties").single { it.string("id") == padding }
            .getValue("stateSupport").jsonObject
        assertEquals(listOf(hovered), support.getValue("stateIds").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("false", support.getValue("combinations").jsonPrimitive.content)
        assertTrue(states.any { it.string("id") == hovered })
    }

    @Test
    fun `unlinked components foreign platforms invalid platforms and missing scopes are rejected`() = withService {
        val fixture = fixture()
        val path = "/api/design-systems/${fixture.alpha}/components"

        assertEquals(HttpStatusCode.NotFound, get("$path/${fixture.webOther}/editor-bundle?platform=web").status)
        assertEquals(HttpStatusCode.NotFound, get("$path/${fixture.composeButton}/editor-bundle?platform=web").status)
        assertEquals(HttpStatusCode.NotFound, get("$path/${fixture.webButton}/editor-bundle?platform=compose").status)
        val foreignProject = service.builder.client.get("$path/${fixture.webButton}/editor-bundle?platform=web") {
            user(project = "project-b", role = "viewer")
        }
        assertEquals(HttpStatusCode.NotFound, foreignProject.status)
        assertEquals(HttpStatusCode.BadRequest, get("$path/${fixture.webButton}/editor-bundle?platform=ios").status)
        assertEquals(HttpStatusCode.BadRequest, get("$path/${fixture.webButton}/editor-bundle").status)
        assertEquals(HttpStatusCode.BadRequest, get("$path/not-a-uuid/editor-bundle?platform=web").status)

        val withoutScope = service.builder.client.get("$path/${fixture.webButton}/editor-bundle?platform=web") {
            header("X-Actor-Type", "personal_access_token")
            header("X-Personal-Access-Token-Id", "key-1")
            header("X-User-Id", "integration-owner")
            header("X-Project-Role", "owner")
            header("X-Project-Id", "project-a")
            header("X-Project-Scopes", "components:read")
        }
        assertEquals(HttpStatusCode.Forbidden, withoutScope.status)
    }

    @Test
    fun `a published version is read like the existing routes with the same version`() = withService {
        val fixture = fixture()
        publish(fixture.alpha)
        val version = query(
            "SELECT id::text FROM design_system_versions " +
                "WHERE design_system_id = '${fixture.alpha}' AND status = 'published'",
        )
        imported(fixture.alpha, importBody(fixture.alpha, "web", "button", "secondary", config("shape", listOf("x"))))

        val current = bundle(fixture.alpha, fixture.webButton, "web")
        val published = bundle(fixture.alpha, fixture.webButton, "web", version)

        assertBundleMatchesRoutes(published, fixture.alpha, fixture.webButton, "web", version)
        assertBundleMatchesRoutes(current, fixture.alpha, fixture.webButton, "web")
        assertEquals(1, published.list("appearances").size)
        assertEquals(2, current.list("appearances").size)
        assertNotEquals(published.list("variations").size, current.list("variations").size)
        assertNotEquals(published.getValue("export"), current.getValue("export"))
    }

    @Test
    fun `combination members cost the same number of database calls whatever the number of combinations`() =
        withService {
            val ds = designSystem("combinations")
            val few = component("Few", "compose")
            val many = component("Many", "compose")
            property(few, "gap", "value")
            property(many, "gap", "value")
            imported(ds, importBody(ds, "compose", "few", "default", crossedConfig(combinations = 1)))
            imported(ds, importBody(ds, "compose", "many", "default", crossedConfig(combinations = SIZES)))
            bundle(ds, few, "compose")

            val (fewBundle, fewCalls) = countedBundle(ds, few)
            val (manyBundle, manyCalls) = countedBundle(ds, many)

            assertEquals(1, crossedValues(fewBundle))
            assertEquals(SIZES, crossedValues(manyBundle))
            // Участники сочетаний читаются фиксированным числом запросов на оформление: раньше каждый ключ
            // сочетания стоил отдельного чтения всех участников дизайн-системы.
            assertTrue(fewCalls > 0, "expected a read-only bundle transaction")
            assertEquals(fewCalls, manyCalls, "1 combination: $fewCalls calls, $SIZES combinations: $manyCalls calls")
        }

    @Test
    fun `configuration property catalog is scanned once across large core history in draft and publication`() =
        withService {
            val ds = designSystem("catalog-plan")
            val button = component("PlanButton", "compose")
            val noise = component("CatalogNoise", "compose")
            val other = component("OtherPlanButton", "compose")
            property(button, "gap", "value")
            property(other, "gap", "value")
            query(
                "WITH added AS (INSERT INTO properties(component_id,name,type) " +
                    "SELECT '$noise','noise-'||n,'value' FROM generate_series(1,5000) n RETURNING id) " +
                    "SELECT count(*) FROM added",
            )
            repeat(3) { importFixtureCore(service.postgres) }
            val values = (0 until 55).joinToString(",") {
                """{"name":"s$it","properties":{"gap":{"type":"value","value":$it}}}"""
            }
            val config = """{"invariants":{},"variations":[{"id":"size","name":"size","values":[$values]}]}"""
            imported(ds, importBody(ds, "compose", "planbutton", "default", config))
            imported(ds, importBody(ds, "compose", "planbutton", "compact", config))
            val otherConfig = config.replace("\"value\":54", "\"value\":99")
            imported(ds, importBody(ds, "compose", "otherplanbutton", "default", otherConfig))
            val foreign = designSystem("foreign-plan-history")
            importFixtureCore(service.postgres)
            imported(foreign, importBody(foreign, "compose", "planbutton", "default", config))
            publish(ds)
            val version =
                query("SELECT id FROM design_system_versions WHERE design_system_id='$ds' AND status='published'")
            DriverManager.getConnection(
                service.postgres.jdbcUrl,
                service.postgres.username,
                service.postgres.password,
            ).use {
                it.createStatement().use { statement -> statement.execute("ANALYZE") }
            }
            for (boundary in listOf(null, version)) {
                val (body, statements) = QueryCounter.captureReads { bundle(ds, button, "compose", boundary) }
                assertEquals(2, body.list("appearances").size)
                val sql = statements.first {
                    it.contains(" AS variation_property_values") && it.contains("ORDER BY properties.")
                }
                assertConfigCatalogPlan(service.postgres, ds, boundary, sql)
                val suffix = boundary?.let { "?versionId=$it" }.orEmpty()
                val (export, exportSql) = QueryCounter.captureReads {
                    readPost("/api/design-systems/$ds/component-config/export$suffix", """{"platform":"compose"}""")
                }
                val configs = export.jsonObject.getValue("components").jsonArray.map { it.jsonObject }
                assertEquals(3, configs.size)
                assertEquals(
                    setOf("default", "compact"),
                    configs.filter {
                        it.string("componentName") == "plan-button"
                    }.map { it.string("styleName") }.toSet(),
                )
                for (entry in configs) {
                    val values = entry.getValue("config").jsonObject.getValue("variations").jsonArray
                        .single { it.jsonObject.string("name") == "size" }.jsonObject.getValue("values").jsonArray
                    val last = values.last().jsonObject.getValue("properties").jsonObject
                        .getValue("gap").jsonObject.string("value")
                    assertEquals(if (entry.string("componentName") == "plan-button") "54" else "99", last)
                }
                val configQueries = exportSql.filter {
                    it.contains(" AS variation_property_values") && it.contains("ORDER BY properties.")
                }
                assertEquals(3, configQueries.size)
                configQueries.forEach { assertConfigCatalogPlan(service.postgres, ds, boundary, it) }
            }
        }

    // ── сравнение с существующими маршрутами ───────────────────────────────────────────────────────

    @Suppress("LongMethod")
    private suspend fun assertBundleMatchesRoutes(
        bundle: JsonObject,
        ds: String,
        component: String,
        platform: String,
        version: String? = null,
    ) {
        val v = version?.let { "versionId=$it" }
        fun withVersion(path: String) = v?.let { if ('?' in path) "$path&$it" else "$path?$it" } ?: path

        val componentRow = read(withVersion("/api/design-systems/$ds/components/$component")).jsonObject
        assertEquals(componentRow, bundle.getValue("component"))

        val appearances = read(withVersion("/api/design-systems/$ds/appearances")).objects()
            .filter { it.string("designSystemId") == ds && it.string("componentId") == component }
        assertEquals(appearances.byId(), bundle.list("appearances").byId())

        val names = """["${componentRow.string("name").lowercase()}"]"""
        val export = readPost(
            withVersion("/api/design-systems/$ds/component-config/export"),
            """{"platform":"$platform","components":$names,"editorIds":true}""",
        )
        assertEquals(export, bundle.getValue("export"))
        // Выгрузка в бандле несёт ID вариаций и стилей: редактор сопоставляет оси и значения по ним.
        val axes = bundle.getValue("export").jsonObject.getValue("components").jsonArray
            .flatMap { it.jsonObject.getValue("config").jsonObject.getValue("variations").jsonArray }
        assertTrue(axes.isNotEmpty())
        assertTrue(axes.all { it.jsonObject.string("variationId").isNotEmpty() })
        assertTrue(
            axes.flatMap { it.jsonObject.getValue("values").jsonArray }
                .all { it.jsonObject.string("styleId").isNotEmpty() },
        )

        val properties = read(withVersion("/api/design-systems/$ds/components/$component/properties")).objects()
        assertEquals(properties.byId(), bundle.list("properties").byId())
        val propertyIds = properties.map { it.string("id") }.toSet()

        val params = read(withVersion("/api/design-systems/$ds/property-platform-params")).objects()
            .filter { it.string("propertyId") in propertyIds }
        assertEquals(params.byId(), bundle.list("platformParams").byId())

        val propertyVariations = read(withVersion("/api/design-systems/$ds/property-variations")).objects()
            .filter { it.string("propertyId") in propertyIds }
        assertEquals(propertyVariations.byId(), bundle.list("propertyVariations").byId())

        val variations = read(withVersion("/api/design-systems/$ds/components/$component/variations")).objects()
        assertEquals(variations.byId(), bundle.list("variations").byId())

        val styles = read(withVersion("/api/design-systems/$ds/components/$component/styles")).objects()
        assertEquals(styles.byId(), bundle.list("styles").byId())

        val adapter: JsonElement = if (platform == "web") {
            readPost(withVersion("/api/design-systems/$ds/component-config/web-adapter"), """{}""")
                .jsonArray.map { it.jsonObject }.firstOrNull { it.string("name") == componentRow.string("name") }
                ?: JsonNull
        } else {
            JsonNull
        }
        assertEquals(adapter, bundle.getValue("webAdapter"))

        val dependencies = read(withVersion("/api/design-systems/$ds/component-deps")).objects()
            .filter { it.string("parentId") == component || it.string("childId") == component }
        assertEquals(dependencies.byId(), bundle.list("dependencies").byId())

        val linked = read(withVersion("/api/design-systems/$ds/design-system-components")).objects()
            .filter { it.string("designSystemId") == ds }
            .map { it.string("componentId") }.toSet()
        val otherIds = dependencies.flatMap { listOf(it.string("parentId"), it.string("childId")) }
            .filter { it != component }.toSet()
        val dependencyComponents = read(withVersion("/api/design-systems/$ds/components")).objects().filter {
            it.string("id") in otherIds && it.string("id") in linked && it.string("platform") == platform
        }
        assertEquals(dependencyComponents.byId(), bundle.list("dependencyComponents").byId())
    }

    // ── фикстуры ───────────────────────────────────────────────────────────────────────────────────

    private class Fixture(
        val alpha: String,
        val webButton: String,
        val webIcon: String,
        val webOther: String,
        val composeButton: String,
        val composeBadge: String,
    )

    @Suppress("LongMethod")
    private suspend fun fixture(): Fixture {
        val alpha = designSystem("alpha")
        val beta = designSystem("beta")
        val webButton = component("Button", "web")
        val webIcon = component("Icon", "web")
        val webOther = component("Other", "web")
        val composeButton = component("Button", "compose")
        val composeBadge = component("Badge", "compose")

        imported(alpha, importBody(alpha, "web", "button", "default", config("size", listOf("s", "m"))))
        imported(alpha, importBody(alpha, "web", "icon", "default", config("size", listOf("s"))))
        imported(beta, importBody(beta, "web", "button", "default", config("tone", listOf("a"))))
        // Other читается проектом, но привязан только к beta.
        imported(beta, importBody(beta, "web", "other", "default", config("tone", listOf("a"))))
        imported(alpha, importBody(alpha, "compose", "button", "default", config("size", listOf("s", "m"))))
        imported(alpha, importBody(alpha, "compose", "badge", "default", config("size", listOf("s"))))

        val padding = property(webButton, "padding", "dimension")
        val fill = property(webButton, "fill", "color")
        property(webIcon, "glyph", "value")
        val composePadding = property(composeButton, "padding", "dimension")
        created(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$padding","platform":"web","name":"padding"}""",
        )
        created(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$fill","platform":"web","name":"background"}""",
        )
        created(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$composePadding","platform":"compose","name":"paddingValues"}""",
        )
        val size = read("/api/design-systems/$alpha/components/$webButton/variations").objects()
            .single { it.string("name") == "size" }.string("id")
        created("/api/design-systems/$alpha/property-variations", """{"propertyId":"$padding","variationId":"$size"}""")
        val composeSize = read("/api/design-systems/$alpha/components/$composeButton/variations").objects()
            .single { it.string("name") == "size" }.string("id")
        created(
            "/api/design-systems/$alpha/property-variations",
            """{"propertyId":"$composePadding","variationId":"$composeSize"}""",
        )

        created(
            "/api/design-systems/catalog/component-deps",
            """{"parentId":"$webButton","childId":"$webIcon","type":"compose"}""",
        )
        created(
            "/api/design-systems/catalog/component-deps",
            """{"parentId":"$webOther","childId":"$webButton","type":"reuse"}""",
        )
        created(
            "/api/design-systems/catalog/component-deps",
            """{"parentId":"$webButton","childId":"$composeBadge","type":"reuse"}""",
        )
        created(
            "/api/design-systems/catalog/component-deps",
            """{"parentId":"$composeButton","childId":"$composeBadge","type":"compose","order":0}""",
        )
        return Fixture(alpha, webButton, webIcon, webOther, composeButton, composeBadge)
    }

    /** Вариации size (одинаковые у всех) и view, у значения default которой [combinations] пересечений с size. */
    private fun crossedConfig(combinations: Int): String {
        val sizes = (0 until SIZES).joinToString(",") { """{"name":"s$it","properties":{}}""" }
        val crossed = (0 until combinations).joinToString("") {
            """,{"name":"default","targets":[{"properties":[{"id":"size","value":"s$it"}]}],""" +
                """"properties":{"gap":{"type":"value","value":$it}}}"""
        }
        return """{"invariants":{},"variations":[{"id":"size","name":"size","values":[$sizes]},""" +
            """{"id":"view","name":"view","values":[{"name":"default","properties":{}}$crossed]}]}"""
    }

    private suspend fun countedBundle(ds: String, component: String): Pair<JsonObject, Long> =
        QueryCounter.countRequest { correlationId -> bundle(ds, component, "compose", correlationId = correlationId) }

    /** Число значений вариаций с пересечениями в выгрузке бандла. */
    private fun crossedValues(bundle: JsonObject): Int = bundle.getValue("export").jsonObject
        .getValue("components").jsonArray.sumOf { component ->
            component.jsonObject.getValue("config").jsonObject.getValue("variations").jsonArray.sumOf { variation ->
                variation.jsonObject.getValue("values").jsonArray.count { "targets" in it.jsonObject }
            }
        }

    private suspend fun designSystem(name: String): String = id(
        created("/api/design-systems", """{"name":"$name","projectName":"$name"}""", admin = false),
    )

    private suspend fun component(name: String, platform: String): String =
        id(
            created(
                "/api/design-systems/catalog/components",
                """{"name":"$name","platform":"$platform"}""",
                admin = true,
            ),
        )

    private suspend fun property(component: String, name: String, type: String): String =
        id(
            created(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$component","name":"$name","type":"$type"}""",
                admin = true,
            ),
        )

    private fun config(axis: String, values: List<String>): String {
        val axisValues = values.joinToString(",") { """{"name":"$it","properties":{}}""" }
        return """{"colorSchemeVariationId":"view","invariants":{},"variations":[
            {"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
            {"id":"$axis","name":"$axis","values":[$axisValues]}]}"""
    }

    private fun importBody(ds: String, platform: String, component: String, style: String, config: String) =
        """{"platform":"$platform","meta":{"name":"fixture","source":"kotlin-test"},
           "dryRun":false,"components":[{"componentName":"$component","styleName":"$style","config":$config}]}"""

    private suspend fun imported(ds: String, body: String) {
        val response = post("/api/design-systems/$ds/component-config/import", body, admin = true)
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val rejected = json.parseToJsonElement(response.bodyAsText()).jsonObject["rejected"]?.jsonArray.orEmpty()
        assertTrue(rejected.isEmpty(), response.bodyAsText())
    }

    private suspend fun publish(ds: String) {
        val draft = "SELECT %s FROM design_system_versions WHERE design_system_id = '$ds' AND status = 'draft'"
        val response = post(
            "/api/design-systems/$ds/versions",
            """{"draftId":"${query(draft.format("id::text"))}",""" +
                """"draftRevision":${query(draft.format("resolved_draft_revision(id)::text"))},""" +
                """"version":"2.0.0","changelog":"fixture"}""",
            role = "owner",
            key = "publish-$ds",
        )
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
    }

    // ── чтение ответов ─────────────────────────────────────────────────────────────────────────────

    private suspend fun bundle(
        ds: String,
        component: String,
        platform: String,
        version: String? = null,
        correlationId: String? = null,
    ): JsonObject {
        val suffix = version?.let { "&versionId=$it" }.orEmpty()
        val response = service.builder.client.get(
            "/api/design-systems/$ds/components/$component/editor-bundle?platform=$platform$suffix",
        ) {
            user(role = "viewer")
            correlationId?.let { header("X-Correlation-Id", it) }
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        assertEquals(EXPECTED_FIELDS, body.keys)
        return body
    }

    private suspend fun read(path: String): JsonElement {
        val response = get(path)
        assertEquals(HttpStatusCode.OK, response.status, "$path: ${response.bodyAsText()}")
        return json.parseToJsonElement(response.bodyAsText())
    }

    private suspend fun readPost(path: String, body: String): JsonElement {
        val response = post(path, body)
        assertEquals(HttpStatusCode.OK, response.status, "$path: ${response.bodyAsText()}")
        return json.parseToJsonElement(response.bodyAsText())
    }

    private suspend fun created(path: String, body: String, admin: Boolean = true): String {
        val response = post(path, body, admin = admin, role = "owner")
        assertEquals(HttpStatusCode.Created, response.status, "$path: ${response.bodyAsText()}")
        return response.bodyAsText()
    }

    private fun JsonElement.objects(): List<JsonObject> = jsonArray.map { it.jsonObject }

    private fun JsonObject.list(name: String): List<JsonObject> = getValue(name).jsonArray.map { it.jsonObject }

    private fun List<JsonObject>.byId(): List<JsonObject> = sortedBy { it.string("id") }

    private fun JsonObject.string(name: String): String =
        getValue(name).let { if (it is JsonNull) "" else it.jsonPrimitive.content }

    private fun id(body: String): String = json.parseToJsonElement(body).jsonObject.string("id")

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend ComponentEditorBundleHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                service = Service(postgres, this)
                kotlinx.coroutines.runBlocking { body() }
            }
        }
    }

    private suspend fun post(
        path: String,
        body: String,
        admin: Boolean = false,
        role: String = "viewer",
        key: String? = null,
    ): HttpResponse = service.builder.client.post(path) {
        if (admin) admin() else user(role = role)
        key?.let { header("Idempotency-Key", it) }
        contentType(ContentType.Application.Json)
        setBody(body)
    }.also { response ->
        if (path.startsWith("/api/design-systems/catalog/") && response.status.value < 300) {
            importFixtureCore(service.postgres)
        }
    }

    private suspend fun get(path: String): HttpResponse = service.builder.client.get(path) { user(role = "viewer") }

    private fun HttpRequestBuilder.admin() {
        header("X-Actor-Type", "user")
        header("X-User-Id", "integration-admin")
        header("X-Project-Id", "global")
        header("X-System-Admin", "true")
    }

    private fun HttpRequestBuilder.user(project: String = "project-a", role: String) {
        header("X-Actor-Type", "user")
        header("X-User-Id", "integration-user")
        header("X-Project-Id", project)
        header("X-Project-Role", role)
        header("X-System-Admin", "false")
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
        const val SIZES = 8
        val EXPECTED_FIELDS = setOf(
            "component",
            "appearances",
            "export",
            "properties",
            "platformParams",
            "propertyVariations",
            "variations",
            "styles",
            "webAdapter",
            "dependencies",
            "dependencyComponents",
            "states",
        )
    }
}
