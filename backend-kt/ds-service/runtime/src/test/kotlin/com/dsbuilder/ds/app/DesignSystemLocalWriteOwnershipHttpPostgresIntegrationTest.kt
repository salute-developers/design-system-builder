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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Право записи данных одной дизайн-системы не зависит от того, подключён ли компонент к дизайн-системам других
 * проектов или к глобальной дизайн-системе; общий каталог и чужие дизайн-системы остаются закрыты.
 */
@Suppress("TooManyFunctions")
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class DesignSystemLocalWriteOwnershipHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a member writes the data of the own design system for a component shared with another project`() =
        withService {
            val fixture = fixture()
            val own = fixture.own
            val app = fixture.ownAppearance
            val styleA = style(own, "size", "a")
            val styleDefault = style(own, "view", "default")

            // Значения через редактор: база (инвариант), стиль (вариация) и пересечение двух стилей.
            assertOk(setValue(own, app, fixture.padding, emptyList(), "1"))
            assertOk(setValue(own, app, fixture.padding, listOf(styleA), "2"))
            assertOk(setValue(own, app, fixture.padding, listOf(styleA, styleDefault), "3"))

            // Прямые маршруты автосохранения, на которых тестировщик получал 404.
            val vpv = query(
                "SELECT id FROM variation_property_values WHERE design_system_id = '$own' " +
                    "AND property_id = '${fixture.padding}' AND style_id = '$styleA'",
            )
            assertOk(member(A).patch("/api/design-systems/$own/variation-property-values/$vpv", """{"value":"7"}"""))
            val ipv = query(
                "SELECT id FROM invariant_property_values WHERE design_system_id = '$own' " +
                    "AND property_id = '${fixture.padding}'",
            )
            assertOk(member(A).patch("/api/design-systems/$own/invariant-property-values/$ipv", """{"value":"8"}"""))

            assertOk(
                member(A).post(
                    "/api/design-systems/$own/style-combinations",
                    """{"propertyId":"${fixture.fill}","appearanceId":"$app","combinationKey":"view=default","value":"#fff",""" +
                        """"stateSetId":"${query("SELECT id FROM state_sets WHERE cardinality(state_ids) = 0 LIMIT 1")}"}""",
                ),
            )
            assertOk(
                member(A).post(
                    "/api/design-systems/$own/property-variations",
                    """{"propertyId":"${fixture.fill}","variationId":"${variation(own, "size")}"}""",
                ),
            )
            assertOk(
                member(A).post(
                    "/api/design-systems/$own/variation-platform-param-adjustments",
                    """{"vpvId":"$vpv","platformParamId":"${fixture.paddingParam}","value":"2"}""",
                ),
            )
            assertOk(
                member(A).post(
                    "/api/design-systems/$own/component-reuse-configs",
                    """{"componentDepId":"${fixture.dependency}","appearanceId":"${fixture.ownIconAppearance}",""" +
                        """"variationId":"${variation(own, "size", "Icon")}","styleId":"${style(own, "size", "a", "Icon")}"}""",
                ),
            )
            assertOk(
                member(A).post("/api/design-systems/$own/appearances/new", """{"componentId":"${fixture.button}"}"""),
            )
            assertOk(member(A).post("/api/design-systems/$own/appearances/$app/axes", """{"name":"shape"}"""))
            assertOk(member(A).post("/api/design-systems/$own/appearances/$app/duplicate", """{"name":"copy"}"""))
            assertEquals(
                "8",
                query(
                    "SELECT value FROM invariant_property_value_revisions WHERE invariant_property_value_id = '$ipv' ORDER BY version_sequence_number DESC LIMIT 1",
                ),
            )
        }

    @Test
    fun `another project design system a component without a link and the shared catalog stay closed`() =
        withService {
            val fixture = fixture()
            val other = fixture.other
            val before = otherRevisions(other)

            val foreignValue = member(A).put(
                "/api/design-systems/$other/appearances/${fixture.otherAppearance}/property-values",
                """{"propertyId":"${fixture.padding}","styleIds":[],"states":[],"value":"9"}""",
            )
            assertEquals(HttpStatusCode.NotFound, foreignValue.status, foreignValue.bodyAsText())
            val foreignVpv = query(
                "SELECT id FROM variation_property_values WHERE design_system_id = '$other' LIMIT 1",
            )
            val foreignPatch = member(A).patch(
                "/api/design-systems/$other/variation-property-values/$foreignVpv",
                """{"value":"9"}""",
            )
            assertEquals(HttpStatusCode.NotFound, foreignPatch.status, foreignPatch.bodyAsText())
            assertEquals(before, otherRevisions(other), "данные дизайн-системы проекта B не изменились")

            // Компонент подключён только к дизайн-системе проекта B: оформление в своей дизайн-системе не создаётся.
            val unlinked = member(A).post(
                "/api/design-systems/${fixture.own}/appearances/new",
                """{"componentId":"${fixture.lonely}"}""",
            )
            assertEquals(HttpStatusCode.NotFound, unlinked.status, unlinked.bodyAsText())
            assertEquals(
                "0",
                query(
                    "SELECT count(*) FROM appearances WHERE design_system_id = '${fixture.own}' AND component_id = '${fixture.lonely}'",
                ),
            )

            val component = member(A).patch(
                "/api/design-systems/catalog/components/${fixture.button}",
                """{"description":"must stay shared"}""",
            )
            assertEquals(HttpStatusCode.NotFound, component.status, component.bodyAsText())
            val property = member(A).patch(
                "/api/design-systems/catalog/properties/${fixture.padding}",
                """{"description":"must stay shared"}""",
            )
            assertEquals(HttpStatusCode.NotFound, property.status, property.bodyAsText())
            assertEquals(
                "0",
                query(
                    "SELECT count(*) FROM properties WHERE id = '${fixture.padding}' AND description = 'must stay shared'",
                ),
            )
        }

    @Test
    fun `a nested style reference of a shared component does not add a dependency to the shared catalog`() =
        withService {
            val fixture = fixture()
            val own = fixture.own
            val nested = catalog(
                "/api/design-systems/catalog/properties",
                """{"componentId":"${fixture.button}","name":"nestedStyle","type":"component_style"}""",
            )
            // Badge, как и Button, подключён к дизайн-системам обоих проектов, связи Button → Badge в каталоге нет.
            catalog("/api/design-systems/catalog/components", """{"name":"Badge","platform":"compose"}""")
            listOf(own, fixture.other).forEach { import(it, "badge", "badge") }
            val deps = query("SELECT count(*) FROM component_deps")

            val missing = member(A).put(
                "/api/design-systems/$own/appearances/${fixture.ownAppearance}/property-values",
                """{"propertyId":"$nested","styleIds":[],"states":[],"value":"badge",""" +
                    """"reference":{"targetAppearanceId":"${appearance(own, "badge")}","styleIds":[]}}""",
            )
            assertEquals(HttpStatusCode.UnprocessableEntity, missing.status, missing.bodyAsText())
            assertEquals(true, missing.bodyAsText().contains("reference_dependency_missing"), missing.bodyAsText())
            assertEquals(deps, query("SELECT count(*) FROM component_deps"), "общий каталог не изменился")

            // Связь Button → Icon уже есть в каталоге: ссылка сохраняется и каталог не меняет.
            assertOk(
                member(A).put(
                    "/api/design-systems/$own/appearances/${fixture.ownAppearance}/property-values",
                    """{"propertyId":"$nested","styleIds":[],"states":[],"value":"icon",""" +
                        """"reference":{"targetAppearanceId":"${fixture.ownIconAppearance}","styleIds":[]}}""",
                ),
            )
            assertEquals(deps, query("SELECT count(*) FROM component_deps"), "общий каталог не изменился")

            // Solo подключён только к дизайн-системе проекта A: его связь с общим Badge добавляется, как и раньше.
            val solo = catalog("/api/design-systems/catalog/components", """{"name":"Solo","platform":"compose"}""")
            val soloNested = catalog(
                "/api/design-systems/catalog/properties",
                """{"componentId":"$solo","name":"nestedStyle","type":"component_style"}""",
            )
            import(own, "solo", "solo")
            assertOk(
                member(A).put(
                    "/api/design-systems/$own/appearances/${appearance(own, "solo")}/property-values",
                    """{"propertyId":"$soloNested","styleIds":[],"states":[],"value":"badge",""" +
                        """"reference":{"targetAppearanceId":"${appearance(own, "badge")}","styleIds":[]}}""",
                ),
            )
            assertEquals(
                "1",
                query(
                    "SELECT count(*) FROM component_deps d JOIN components c ON c.id = d.child_id " +
                        "WHERE d.parent_id = '$solo' AND c.name = 'Badge' AND d.type = 'reuse'",
                ),
            )
        }

    @Test
    fun `a component linked to a global design system stays editable in the own design system`() = withService {
        val fixture = fixture()
        val global = createDesignSystem("gamma", ADMIN)
        importButton(global)
        execute("UPDATE design_systems SET project_id = NULL WHERE id = '$global'")

        assertOk(setValue(fixture.own, fixture.ownAppearance, fixture.padding, emptyList(), "4"))
    }

    // ── fixture ────────────────────────────────────────────────────────────────────────────────────

    private class Fixture(
        val button: String,
        val lonely: String,
        val padding: String,
        val fill: String,
        val paddingParam: String,
        val dependency: String,
        val own: String,
        val other: String,
        val ownAppearance: String,
        val ownIconAppearance: String,
        val otherAppearance: String,
    )

    /**
     * Button и Icon подключены к дизайн-системам проектов A и B, Lonely — только к дизайн-системе проекта B. Оформления
     * и свойства заводит глобальный администратор, участник проекта A — владелец своей дизайн-системы.
     */
    private suspend fun fixture(): Fixture {
        val button = catalog("/api/design-systems/catalog/components", """{"name":"Button","platform":"compose"}""")
        catalog("/api/design-systems/catalog/components", """{"name":"Icon","platform":"compose"}""")
        val lonely = catalog("/api/design-systems/catalog/components", """{"name":"Lonely","platform":"compose"}""")
        val icon = query("SELECT id FROM components WHERE name = 'Icon'")
        val dependency = catalog(
            "/api/design-systems/catalog/component-deps",
            """{"parentId":"$button","childId":"$icon","type":"compose"}""",
        )
        val padding = catalog(
            "/api/design-systems/catalog/properties",
            """{"componentId":"$button","name":"padding","type":"dimension"}""",
        )
        val fill = catalog(
            "/api/design-systems/catalog/properties",
            """{"componentId":"$button","name":"fill","type":"color"}""",
        )
        val paddingParam = catalog(
            "/api/design-systems/catalog/property-platform-params",
            """{"propertyId":"$padding","platform":"compose","name":"padding"}""",
        )
        val own = createDesignSystem("alpha", A)
        val other = createDesignSystem("beta", B)
        listOf(own, other).forEach {
            importButton(it)
            import(it, "icon", "icon")
        }
        import(other, "lonely", "lonely")
        setValueAsAdmin(other)
        return Fixture(
            button = button,
            lonely = lonely,
            padding = padding,
            fill = fill,
            paddingParam = paddingParam,
            dependency = dependency,
            own = own,
            other = other,
            ownAppearance = appearance(own, "default"),
            ownIconAppearance = appearance(own, "icon"),
            otherAppearance = appearance(other, "default"),
        )
    }

    /** Значение в стиле дизайн-системы проекта B: чтобы было что не трогать. */
    private suspend fun setValueAsAdmin(system: String) {
        val padding = query("SELECT id FROM properties WHERE name = 'padding'")
        val response = request(ADMIN).put(
            "/api/design-systems/$system/appearances/${appearance(system, "default")}/property-values",
            """{"propertyId":"$padding","styleIds":["${style(system, "size", "a")}"],"states":[],"value":"5"}""",
        )
        assertOk(response)
    }

    private suspend fun importButton(system: String) = import(system, "button", "default")

    private suspend fun import(system: String, component: String, style: String) {
        val config = """{"colorSchemeVariationId":"view","invariants":{},"variations":[
            {"id":"view","name":"view","values":[{"name":"default","properties":{}}]},
            {"id":"size","name":"size","values":[{"name":"a","properties":{}},{"name":"b","properties":{}}]}]}"""
        val response = request(ADMIN).post(
            "/api/design-systems/$system/component-config/import",
            """{"platform":"compose","meta":{"name":"fixture","source":"kotlin-test"},"dryRun":false,""" +
                """"components":[{"componentName":"$component","styleName":"$style","config":$config}]}""",
        )
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    private suspend fun createDesignSystem(name: String, actor: Actor): String {
        val response = request(actor).post("/api/design-systems", """{"name":"$name","projectName":"$name"}""")
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        importFixtureCore(service.postgres)
        return id(response.bodyAsText())
    }

    private suspend fun catalog(path: String, body: String): String {
        val response = request(ADMIN).post(path, body)
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        importFixtureCore(service.postgres)
        return id(response.bodyAsText())
    }

    private fun appearance(system: String, name: String) = query(
        "SELECT a.id FROM appearances a JOIN LATERAL (SELECT r.name, r.deleted FROM appearance_revisions r " +
            "WHERE r.appearance_id = a.id ORDER BY r.version_sequence_number DESC LIMIT 1) latest ON NOT latest.deleted " +
            "WHERE a.design_system_id = '$system' AND latest.name = '$name'",
    )

    private fun variation(system: String, name: String, component: String = "Button") = query(
        "SELECT v.id FROM variations v JOIN components c ON c.id = v.component_id " +
            "JOIN variation_revisions r ON r.variation_id = v.id " +
            "WHERE v.design_system_id = '$system' AND c.name = '$component' AND r.name = '$name' LIMIT 1",
    )

    private fun style(system: String, variation: String, name: String, component: String = "Button") = query(
        "SELECT s.id FROM styles s JOIN style_revisions r ON r.style_id = s.id " +
            "WHERE s.design_system_id = '$system' AND s.variation_id = '${variation(system, variation, component)}' " +
            "AND r.name = '$name' LIMIT 1",
    )

    /** Число редакций данных компонентов дизайн-системы. */
    private fun otherRevisions(system: String) = query(
        "SELECT (SELECT count(*) FROM variation_property_value_revisions WHERE design_system_id = '$system') + " +
            "(SELECT count(*) FROM invariant_property_value_revisions WHERE design_system_id = '$system') + " +
            "(SELECT count(*) FROM style_combination_revisions WHERE design_system_id = '$system') + " +
            "(SELECT count(*) FROM appearance_revisions WHERE design_system_id = '$system')",
    )

    private suspend fun setValue(
        system: String,
        appearance: String,
        property: String,
        styles: List<String>,
        value: String,
    ): HttpResponse = member(A).put(
        "/api/design-systems/$system/appearances/$appearance/property-values",
        """{"propertyId":"$property","styleIds":[${styles.joinToString(
            ",",
        ) { "\"$it\"" }}],"states":[],"value":"$value"}""",
    )

    private suspend fun assertOk(response: HttpResponse) {
        val body = response.bodyAsText()
        assertEquals(true, response.status.value in 200..299, "${response.status}: $body")
    }

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private data class Actor(val project: String, val admin: Boolean)

    private inner class Client(private val actor: Actor) {
        suspend fun post(path: String, body: String) = service.builder.client.post(path) { send(body) }
        suspend fun put(path: String, body: String) = service.builder.client.put(path) { send(body) }
        suspend fun patch(path: String, body: String) = service.builder.client.patch(path) { send(body) }
        suspend fun get(path: String) = service.builder.client.get(path) { actor(actor) }

        private fun HttpRequestBuilder.send(body: String) {
            actor(actor)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }

    private fun member(actor: Actor) = Client(actor)
    private fun request(actor: Actor) = Client(actor)

    private fun HttpRequestBuilder.actor(actor: Actor) {
        header("X-Actor-Type", "user")
        header("X-User-Id", if (actor.admin) "integration-admin" else "integration-${actor.project}")
        header("X-Project-Id", actor.project)
        if (!actor.admin) header("X-Project-Role", "owner")
        header("X-System-Admin", actor.admin.toString())
    }

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend DesignSystemLocalWriteOwnershipHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication {
                application { partialCatalogModule(configuration(postgres)) }
                service = Service(postgres, this)
                kotlinx.coroutines.runBlocking { body() }
            }
        }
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

    private fun id(body: String): String = json.parseToJsonElement(body).jsonObject.getValue("id").jsonPrimitive.content

    private fun query(sql: String): String = DriverManager.getConnection(
        service.postgres.jdbcUrl,
        service.postgres.username,
        service.postgres.password,
    ).use {
        it.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                check(rows.next()) { "no rows: $sql" }
                rows.getString(1)
            }
        }
    }

    private fun execute(sql: String) = DriverManager.getConnection(
        service.postgres.jdbcUrl,
        service.postgres.username,
        service.postgres.password,
    ).use { it.createStatement().use { statement -> statement.executeUpdate(sql) } }

    private companion object {
        val A = Actor("project-a", admin = false)
        val B = Actor("project-b", admin = false)
        val ADMIN = Actor("global", admin = true)
    }
}
