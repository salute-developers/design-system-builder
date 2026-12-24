@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Оси вариации принадлежат дизайн-системе: изоляция, права, конфликт имён и версионирование в черновике. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class VariationAxesHttpPostgresIntegrationTest {
    private val json = Json { ignoreUnknownKeys = false }

    @Test
    fun `two design systems own separate axes of one component and editing one leaves the other`() = withService {
        val component = component("Button")
        val systemA = designSystem("alpha", component)
        val systemB = designSystem("beta", component)
        val sizeA = createAxis(systemA, component, "size")
        val sizeB = createAxis(systemB, component, "size")
        assertNotEquals(sizeA, sizeB)

        assertEquals(listOf(sizeA), axisIds(component, systemA))
        assertEquals(listOf(sizeB), axisIds(component, systemB))
        assertEquals(
            HttpStatusCode.NotFound,
            adminGet("/api/design-systems/catalog/components/$component/variations").status,
        )
        assertEquals(
            systemA,
            field(adminGet("/api/design-systems/$systemA/variations/$sizeA").bodyAsText(), "designSystemId"),
        )

        // Структуру второй системы меняют независимо: переименование и вторая ось не видны в первой.
        val renamed = patch("/api/design-systems/$systemB/variations/$sizeB", """{"name":"scale"}""")
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())
        createAxis(systemB, component, "shape")
        assertEquals(listOf("size"), axisNames(component, systemA))
        assertEquals(setOf("scale", "shape"), axisNames(component, systemB).toSet())
    }

    @Test
    fun `axis creation validates the design system the name and the component link`() = withService {
        val component = component("Button")
        val other = component("Badge")
        val system = designSystem("alpha", component)

        val withoutSystem =
            post(
                "/api/design-systems/not-a-uuid/variations",
                """{"componentId":"$component","name":"size"}""",
                admin = true,
            )
        assertEquals(HttpStatusCode.BadRequest, withoutSystem.status, withoutSystem.bodyAsText())
        createAxis(system, component, "size")
        val duplicate = post(
            "/api/design-systems/$system/variations",
            """{"componentId":"$component","name":"size"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Conflict, duplicate.status, duplicate.bodyAsText())
        val unlinked = post(
            "/api/design-systems/$system/variations",
            """{"componentId":"$other","name":"size"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.NotFound, unlinked.status, unlinked.bodyAsText())
        val taken = createAxis(system, component, "shape")
        val clash = patch("/api/design-systems/$system/variations/$taken", """{"name":"size"}""")
        assertEquals(HttpStatusCode.Conflict, clash.status, clash.bodyAsText())
    }

    @Test
    fun `a project owner renames an axis of the own design system and a viewer cannot`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val axis = createAxis(system, component, "size")

        createAxis(system, component, "shape")
        val denied =
            patch("/api/design-systems/$system/variations/$axis", """{"name":"shape"}""", admin = false, viewer = true)
        assertTrue(
            denied.status == HttpStatusCode.Forbidden || denied.status == HttpStatusCode.NotFound,
            denied.bodyAsText(),
        )
        assertEquals(setOf("size", "shape"), axisNames(component, system).toSet())

        val allowed =
            patch("/api/design-systems/$system/variations/$axis", """{"name":"scale"}""", admin = false, owner = true)
        assertEquals(HttpStatusCode.OK, allowed.status, allowed.bodyAsText())
        assertEquals(setOf("scale", "shape"), axisNames(component, system).toSet())
    }

    @Test
    fun `an axis rename is a draft revision and the published version keeps the old name`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val axis = createAxis(system, component, "size")
        val versionId = publish(system)

        val renamed = patch("/api/design-systems/$system/variations/$axis", """{"name":"scale"}""")
        assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())

        assertEquals("scale", field(adminGet("/api/design-systems/$system/variations/$axis").bodyAsText(), "name"))
        assertEquals(
            "size",
            field(adminGet("/api/design-systems/$system/variations/$axis?versionId=$versionId").bodyAsText(), "name"),
        )
        assertEquals("2", query("SELECT count(*) FROM variation_revisions WHERE variation_id = '$axis'"))
    }

    @Test
    fun `legacy axis and attachment are one paged action reverted in one addressed command`() = withService {
        val component = component("Button")
        val system = designSystem("legacy", component)
        val appearance = id(
            post(
                "/api/design-systems/$system/appearances",
                """{"componentId":"$component","name":"default"}""",
                admin = true,
            ).bodyAsText(),
        )
        val baseAxis = createAxis(system, component, "base")
        declareAxis(system, appearance, baseAxis, 0)
        publish(system)
        val axis = createAxis(system, component, "size")
        val link = declareAxis(system, appearance, axis, 1)
        DriverManager.getConnection(
            service.postgres.jdbcUrl,
            service.postgres.username,
            service.postgres.password,
        ).use {
            it.createStatement().use { statement ->
                statement.executeUpdate(
                    """
                    UPDATE entity_edit_states SET journal_action_id=NULL
                    WHERE design_system_version_id=(SELECT id FROM design_system_versions
                        WHERE design_system_id='$system' AND status='draft')
                    """.trimIndent(),
                )
            }
        }
        suspend fun read(path: String) = json.parseToJsonElement(get(path).bodyAsText()).jsonObject
        val root = "/api/design-systems/$system/changes"
        val page = read("$root/actions?limit=1")
        assertEquals(
            "1",
            page.getValue("summary").jsonObject.getValue("total").jsonPrimitive.content,
            page.toString(),
        )
        val action = page.getValue("items").jsonArray.single().jsonObject
        assertEquals(axis, action.getValue("entityId").jsonPrimitive.content)
        assertEquals(link, action.getValue("relatedSubject").jsonObject.getValue("entityId").jsonPrimitive.content)
        val actionId = action.getValue("actionId").jsonPrimitive.content
        val snapshot = page.getValue("snapshot").jsonPrimitive.content
        val detailPath = "$root/actions/$actionId?snapshot=$snapshot"
        val first = read("$detailPath&limit=1")
        assertEquals(1, first.getValue("items").jsonArray.size)
        val next = first.getValue("nextCursor").jsonPrimitive.content
        val second = read("$detailPath&limit=1&cursor=$next")
        assertEquals(1, second.getValue("items").jsonArray.size)
        assertNotEquals(first.getValue("items"), second.getValue("items"))
        val details = read(detailPath).getValue("items").jsonArray
        assertEquals(
            setOf(axis, link),
            details.map { it.jsonObject.getValue("entityId").jsonPrimitive.content }.toSet(),
        )
        val targets = kotlinx.serialization.json.JsonArray(
            details.map { raw ->
                val item = raw.jsonObject
                JsonObject(
                    mapOf(
                        "entityType" to item.getValue("entityType"),
                        "entityId" to item.getValue("entityId"),
                        "expectedRevision" to item.getValue("editRevision"),
                    ),
                )
            },
        )
        val body = JsonObject(
            mapOf(
                "draftId" to page.getValue("context").jsonObject.getValue("draftId"),
                "targets" to targets,
            ),
        )
        val reverted = post(
            "$root/revert-by-address",
            body.toString(),
            owner = true,
            idempotencyKey = "legacy-axis-pair-revert",
        )
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(listOf(baseAxis), axisIds(component, system))
        assertTrue(read("$root/actions").getValue("items").jsonArray.isEmpty())
    }

    @Test
    fun `a created axis is a journal change and reverting it removes the axis`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val axis = createAxis(system, component, "size")

        val journal = json.parseToJsonElement(get("/api/design-systems/$system/changes").bodyAsText()).jsonArray
        val change = journal.map { it.jsonObject }.first { it["entityId"]?.jsonPrimitive?.content == axis }
        assertEquals("variation", change.getValue("entityType").jsonPrimitive.content)
        assertEquals("created", change.getValue("operation").jsonPrimitive.content.lowercase())

        val reverted = revertAxisChange(system, change, "variation-axis-revert")
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(emptyList(), axisIds(component, system))
        assertEquals("0", query("SELECT count(*) FROM variations WHERE id = '$axis'"))
    }

    @Test
    fun `reverting an axis rename restores the previous name`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val axis = createAxis(system, component, "size")
        publish(system)
        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/$system/variations/$axis", """{"name":"scale"}""").status,
        )
        assertEquals(listOf("scale"), axisNames(component, system))

        val journal = json.parseToJsonElement(get("/api/design-systems/$system/changes").bodyAsText()).jsonArray
        val change = journal.map { it.jsonObject }.first { it["entityId"]?.jsonPrimitive?.content == axis }
        val reverted = revertAxisChange(system, change, "variation-rename-revert")
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(listOf("size"), axisNames(component, system))
    }

    @Test
    fun `reverting an axis creation is rejected while a style still uses the axis`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val axis = createAxis(system, component, "size")
        val style = post(
            "/api/design-systems/$system/styles",
            """{"variationId":"$axis","name":"m"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, style.status, style.bodyAsText())

        val journal = json.parseToJsonElement(get("/api/design-systems/$system/changes").bodyAsText()).jsonArray
        val change = journal.map { it.jsonObject }.first { it["entityId"]?.jsonPrimitive?.content == axis }
        val reverted = revertAxisChange(system, change, "variation-axis-revert-conflict")
        assertEquals(HttpStatusCode.Conflict, reverted.status, reverted.bodyAsText())
        assertEquals(listOf(axis), axisIds(component, system))
    }

    @Test
    fun `two design systems importing the same axis get separate records`() = withService {
        val component = component("Button")
        val systemA = designSystem("alpha", component)
        val systemB = designSystem("beta", component)
        listOf(systemA, systemB).forEach { system ->
            val imported = post(
                "/api/design-systems/$system/component-config/import",
                """{"platform":"web","meta":{"name":"fixture","source":"kotlin-test"},""" +
                    """"dryRun":false,"components":[{"componentName":"Button","styleName":"default","config":""" +
                    """{"invariants":{},"variations":[{"id":"size","name":"size","values":[{"name":"m"}]}]}}]}""",
                editor = true,
            )
            assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        }
        // Импорт без `view` добавляет её второй осью.
        assertEquals(listOf("size", "view"), axisNames(component, systemA))
        assertEquals(listOf("size", "view"), axisNames(component, systemB))
        val idsA = axisIds(component, systemA)
        val idsB = axisIds(component, systemB)
        assertTrue(idsA.none(idsB::contains))
        assertEquals("2", query("SELECT count(*) FROM variations WHERE design_system_id = '$systemA'"))
        assertEquals("2", query("SELECT count(*) FROM variations WHERE design_system_id = '$systemB'"))
        assertEquals(
            "0",
            query(
                "SELECT count(*) FROM property_variations link JOIN variations axis ON axis.id = link.variation_id " +
                    "WHERE link.design_system_id <> axis.design_system_id",
            ),
        )
    }

    @Test
    fun `a project owner manages axes of the own design system although the component is shared with a foreign one`() =
        withService {
            val component = component("Button")
            val own = designSystem("alpha", component)
            val foreign = id(
                post("/api/design-systems", """{"name":"base","projectName":"base"}""", admin = true).bodyAsText(),
            )
            val linked = post(
                "/api/design-systems/$foreign/design-system-components",
                """{"componentId":"$component"}""",
                admin = true,
            )
            assertEquals(HttpStatusCode.Created, linked.status, linked.bodyAsText())
            val foreignAxis = createAxis(foreign, component, "size")

            val created = post(
                "/api/design-systems/$own/variations",
                """{"componentId":"$component","name":"size"}""",
                owner = true,
            )
            assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
            val ownAxis = id(created.bodyAsText())
            val renamed =
                patch(
                    "/api/design-systems/$own/variations/$ownAxis",
                    """{"name":"scale"}""",
                    admin = false,
                    owner = true,
                )
            assertEquals(HttpStatusCode.OK, renamed.status, renamed.bodyAsText())

            val denied =
                patch(
                    "/api/design-systems/$foreign/variations/$foreignAxis",
                    """{"name":"scale"}""",
                    admin = false,
                    owner = true,
                )
            assertTrue(
                denied.status == HttpStatusCode.Forbidden || denied.status == HttpStatusCode.NotFound,
                denied.bodyAsText(),
            )
            val deniedCreate = post(
                "/api/design-systems/$foreign/variations",
                """{"componentId":"$component","name":"shape"}""",
                owner = true,
            )
            assertEquals(HttpStatusCode.NotFound, deniedCreate.status, deniedCreate.bodyAsText())
        }

    @Test
    fun `axis rename revert rejects effective appearance name conflict and preserves the draft`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val size = createAxis(system, component, "size")
        val shape = createAxis(system, component, "shape")
        val appearance = id(
            post(
                "/api/design-systems/$system/appearances",
                """{"componentId":"$component","name":"default"}""",
                admin = true,
            ).bodyAsText(),
        )
        declareAxis(system, appearance, size, 0)
        val shapeAxis = declareAxis(system, appearance, shape, 1)
        val published = publish(system)
        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/$system/variations/$size", """{"name":"scale"}""").status,
        )
        for ((index, displayName) in listOf("size", " Size ").withIndex()) {
            assertEquals(
                HttpStatusCode.OK,
                patch(
                    "/api/design-systems/$system/appearance-variations/$shapeAxis",
                    """{"displayName":"$displayName"}""",
                ).status,
            )
            val before = draftSnapshot(system)
            val rejected = revertAxis(system, size, "appearance-name-conflict-$index")
            assertEquals(HttpStatusCode.Conflict, rejected.status, rejected.bodyAsText())
            assertEquals(before, draftSnapshot(system))
        }
        assertEquals("scale", field(adminGet("/api/design-systems/$system/variations/$size").bodyAsText(), "name"))
        assertEquals(
            "size",
            field(adminGet("/api/design-systems/$system/variations/$size?versionId=$published").bodyAsText(), "name"),
        )

        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/$system/appearance-variations/$shapeAxis", """{"displayName":null}""").status,
        )
        val reverted = revertAxis(system, size, "appearance-name-resolved")
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(setOf("size", "shape"), axisNames(component, system).toSet())
    }

    @Test
    fun `axis rename revert rejects case insensitive catalog conflict and preserves the draft`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val size = createAxis(system, component, "size")
        val published = publish(system)
        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/$system/variations/$size", """{"name":"scale"}""").status,
        )
        val conflicting = createAxis(system, component, "Size")
        val before = draftSnapshot(system)
        val rejected = revertAxis(system, size, "catalog-name-conflict")
        assertEquals(HttpStatusCode.Conflict, rejected.status, rejected.bodyAsText())
        assertEquals(before, draftSnapshot(system))
        assertEquals(setOf("scale", "Size"), axisNames(component, system).toSet())
        assertEquals(
            "size",
            field(adminGet("/api/design-systems/$system/variations/$size?versionId=$published").bodyAsText(), "name"),
        )

        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/$system/variations/$conflicting", """{"name":"density"}""").status,
        )
        val otherSystem = designSystem("beta", component)
        createAxis(otherSystem, component, "Size")
        val otherComponent = component("Badge")
        val linked = post(
            "/api/design-systems/$system/design-system-components",
            """{"componentId":"$otherComponent"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, linked.status, linked.bodyAsText())
        createAxis(system, otherComponent, "Size")
        val reverted = revertAxis(system, size, "catalog-name-resolved")
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals(setOf("size", "density"), axisNames(component, system).toSet())
        assertEquals(listOf("Size"), axisNames(component, otherSystem))
        assertEquals(listOf("Size"), axisNames(otherComponent, system))
    }

    @Test
    fun `axis rename revert allows an appearance override that keeps effective names distinct`() = withService {
        val component = component("Button")
        val system = designSystem("alpha", component)
        val size = createAxis(system, component, "size")
        val shape = createAxis(system, component, "shape")
        val created = post(
            "/api/design-systems/$system/appearances",
            """{"componentId":"$component","name":"default"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val appearance = id(created.bodyAsText())
        val sizeAxis = declareAxis(system, appearance, size, 0)
        val shapeAxis = declareAxis(system, appearance, shape, 1)
        assertEquals(
            HttpStatusCode.OK,
            patch(
                "/api/design-systems/$system/appearance-variations/$sizeAxis",
                """{"displayName":"density"}""",
            ).status,
        )
        publish(system)
        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/$system/variations/$size", """{"name":"scale"}""").status,
        )
        assertEquals(
            HttpStatusCode.OK,
            patch("/api/design-systems/$system/appearance-variations/$shapeAxis", """{"displayName":"size"}""").status,
        )
        val reverted = revertAxis(system, size, "appearance-override-allowed")
        assertEquals(HttpStatusCode.OK, reverted.status, reverted.bodyAsText())
        assertEquals("size", field(adminGet("/api/design-systems/$system/variations/$size").bodyAsText(), "name"))
        assertEquals(
            "density",
            field(adminGet("/api/design-systems/$system/appearance-variations/$sizeAxis").bodyAsText(), "displayName"),
        )
        assertEquals(
            "size",
            field(adminGet("/api/design-systems/$system/appearance-variations/$shapeAxis").bodyAsText(), "displayName"),
        )
    }

    private suspend fun declareAxis(system: String, appearance: String, variation: String, position: Int): String {
        val created = post(
            "/api/design-systems/$system/appearance-variations",
            """{"appearanceId":"$appearance","variationId":"$variation","position":$position}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        return id(created.bodyAsText())
    }

    private suspend fun draftSnapshot(system: String): List<String> = listOf(
        get("/api/design-systems/$system").bodyAsText(),
        get("/api/design-systems/$system/changes").bodyAsText(),
    )

    private suspend fun revertAxis(system: String, axis: String, key: String): HttpResponse {
        val journal = json.parseToJsonElement(get("/api/design-systems/$system/changes").bodyAsText()).jsonArray
        val change = journal.map { it.jsonObject }.first { it["entityId"]?.jsonPrimitive?.content == axis }
        return revertAxisChange(system, change, key)
    }

    private suspend fun revertAxisChange(system: String, change: JsonObject, key: String): HttpResponse {
        val group = journalGroupRevertCommand(system, change) { path ->
            json.parseToJsonElement(get(path).bodyAsText()).jsonObject
        }
        return post(
            group?.path ?: "/api/design-systems/$system/changes/${change.getValue("changeId").jsonPrimitive.content}/revert",
            group?.body ?: "{}",
            owner = true,
            idempotencyKey = key,
            baseRevision = change.getValue("editRevision").jsonPrimitive.content,
        )
    }

    // ── fixtures ───────────────────────────────────────────────────────────────────────────────────

    private suspend fun component(name: String): String =
        id(
            post(
                "/api/design-systems/catalog/components",
                """{"name":"$name","platform":"web"}""",
                admin = true,
            ).bodyAsText(),
        )

    /** Публикует активный черновик системы и возвращает идентификатор опубликованной версии. */
    private suspend fun publish(system: String): String {
        val draft = json.parseToJsonElement(get("/api/design-systems/$system").bodyAsText()).jsonObject
        val published = post(
            "/api/design-systems/$system/versions",
            """{"draftId":${draft.getValue("draftId")},""" +
                """"draftRevision":${draft.getValue("draftRevision")},"version":"1.0.0"}""",
            owner = true,
            idempotencyKey = "variation-axes-publication-$system",
        )
        assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
        return id(published.bodyAsText())
    }

    private suspend fun adminGet(path: String) = get(path, viewer = false, admin = true)

    private suspend fun designSystem(name: String, component: String): String {
        val system = id(
            post("/api/design-systems", """{"name":"$name","projectName":"$name"}""", owner = true).bodyAsText(),
        )
        val linked = post(
            "/api/design-systems/$system/design-system-components",
            """{"componentId":"$component"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, linked.status, linked.bodyAsText())
        return system
    }

    private suspend fun createAxis(system: String, component: String, name: String): String {
        val created = post(
            "/api/design-systems/$system/variations",
            """{"componentId":"$component","name":"$name"}""",
            admin = true,
        )
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        return id(created.bodyAsText())
    }

    private suspend fun axes(component: String, system: String) = json.parseToJsonElement(
        get(
            "/api/design-systems/$system/components/$component/variations",
            viewer = false,
            admin = true,
        ).bodyAsText(),
    ).jsonArray.map { it.jsonObject }

    private suspend fun axisIds(component: String, system: String) =
        axes(component, system).map { it.getValue("id").jsonPrimitive.content }

    private suspend fun axisNames(component: String, system: String) =
        axes(component, system).map { it.getValue("name").jsonPrimitive.content }

    // ── harness ────────────────────────────────────────────────────────────────────────────────────

    private class Service(val postgres: IsolatedPostgresDatabase, val builder: ApplicationTestBuilder)

    private lateinit var service: Service

    private fun withService(body: suspend VariationAxesHttpPostgresIntegrationTest.() -> Unit) {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication(postgres) {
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
        owner: Boolean = false,
        editor: Boolean = false,
        viewer: Boolean = false,
        idempotencyKey: String? = null,
        baseRevision: String? = null,
    ) = service.builder.client.post(path) {
        actor(admin, owner, editor, viewer)
        baseRevision?.let { header("X-DS-Base-Revision", it) }
        idempotencyKey?.let { header("Idempotency-Key", it) }
        contentType(ContentType.Application.Json)
        setBody(body)
    }.also { response ->
        if ((path.startsWith("/api/design-systems/catalog/") || path == "/api/design-systems") &&
            response.status.value < 300
        ) {
            importFixtureCore(service.postgres)
        }
    }

    private suspend fun patch(
        path: String,
        body: String,
        admin: Boolean = true,
        owner: Boolean = false,
        viewer: Boolean = false,
    ) = service.builder.client.patch(path) {
        actor(admin = admin, owner = owner, editor = false, viewer = viewer)
        contentType(ContentType.Application.Json)
        setBody(body)
    }

    private suspend fun get(path: String, viewer: Boolean = true, admin: Boolean = false) =
        service.builder.client.get(path) {
            actor(admin = admin, owner = false, editor = false, viewer = viewer)
        }

    private fun HttpRequestBuilder.actor(admin: Boolean, owner: Boolean, editor: Boolean, viewer: Boolean) {
        val role = when {
            owner -> "owner"
            editor -> "editor"
            viewer -> "viewer"
            else -> "viewer"
        }
        header("X-Actor-Type", "user")
        header("X-User-Id", if (admin) "integration-admin" else "integration-user")
        header("X-Project-Id", if (admin) "global" else "project-a")
        if (!admin) header("X-Project-Role", role)
        header("X-System-Admin", admin.toString())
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

    private fun id(body: String): String = field(body, "id")

    private fun field(body: String, name: String): String =
        json.parseToJsonElement(
            body,
        ).jsonObject.getValue(name).let { if (it is JsonNull) "null" else it.jsonPrimitive.content }

    private fun query(sql: String): String =
        DriverManager.getConnection(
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
}
