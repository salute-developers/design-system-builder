@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import com.dsbuilder.ds.components.data.ComposeComponentSeedResource
import com.dsbuilder.ds.components.data.ExposedComponentDependencyRepository
import com.dsbuilder.ds.components.data.GeneratedDesignSystemComponentInitializer
import com.dsbuilder.ds.core.data.withCoreReadScope
import com.dsbuilder.ds.core.domain.ProjectId
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Проверяет production-создание с полным настоящим Core и отсутствие частичного результата при отказе. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ComposeBaselineHttpPostgresIntegrationTest {
    @Test
    fun `empty and compose-only selections do not require Web Core`() = withService(seedWeb = false) { db ->
        val path = "/api/design-systems"
        val body = """{"name":"empty","projectName":"project","seedPlatforms":[]}"""
        val accepted = api("POST", path, body, "empty", asynchronous = true)
        val result = awaitOperation(java.net.URI(path).resolve(requireNotNull(accepted.headers["Location"])).path)
        assertEquals("succeeded", result.getValue("state").jsonPrimitive.content, result.toString())
        val id = result.getValue("system").jsonObject.getValue("id").jsonPrimitive.content
        assertEquals("0", query(db, "SELECT count(*) FROM design_system_version_core_releases"))
        assertEquals(HttpStatusCode.Created, api("POST", "$path/$id/tenants", """{"name":"first"}""").status)
        checkPublicationWithoutCore("$path/$id")
        assertEquals("0", query(db, "SELECT count(*) FROM design_system_version_core_releases"))
        val compose = body.replace("[]", """["compose"]""")
        assertEquals(HttpStatusCode.Conflict, api("POST", path, compose, "empty", asynchronous = true).status)
        registerCore()
        val created = api("POST", path, compose.replace("empty", "compose"))
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        assertEquals("2", query(db, "SELECT count(*) FROM design_system_version_core_releases"))
    }

    @Test
    fun `queued web selection skips missing Compose Core and rejects invalid platforms`() = withService { db ->
        val path = "/api/design-systems"
        val body = """{"name":"only-web","projectName":"project","seedPlatforms":["web"]}"""
        assertEquals(
            HttpStatusCode.BadRequest,
            api("POST", path, body.replace("web", "unknown"), asynchronous = true).status,
        )
        assertEquals("0", query(db, "SELECT count(*) FROM design_system_creation_operations"))
        val accepted = api("POST", path, body, asynchronous = true)
        val result = awaitOperation(java.net.URI(path).resolve(requireNotNull(accepted.headers["Location"])).path)
        assertEquals("succeeded", result.getValue("state").jsonPrimitive.content, result.toString())
        assertEquals("2", query(db, "SELECT count(*) FROM design_system_version_core_releases"))
    }

    @Test
    fun `ZIP import retries both platforms and commits one design system and theme`() = withService(
        seed = TEXT_COLOR_SEED,
    ) { db ->
        registerCore("1.0.0")
        registerCore("2.0.0") { properties ->
            properties.filterNot {
                it.getValue("name").jsonPrimitive.content == "textColor"
            }
        }
        registerWebCore("0.394.0", missingComponent = "TabItem")
        val bytes = themeImportArchive(false, primaryEnabled = true)
        suspend fun upload() = client.post("/api/design-systems/import") {
            header("X-Actor-Type", "user")
            header("X-User-Id", "admin")
            header("X-Project-Id", "project")
            header("X-Project-Role", "owner")
            header("Idempotency-Key", "zip-both")
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "archive",
                            bytes,
                            io.ktor.http.Headers.build {
                                append("Content-Disposition", "filename=theme.zip")
                                append("Content-Type", "application/zip")
                            },
                        )
                    },
                ),
            )
        }
        val response = upload()
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        assertEquals(response.bodyAsText(), upload().bodyAsText())
        assertEquals("1", query(db, "SELECT count(*) FROM design_systems"))
        assertEquals("1", query(db, "SELECT count(*) FROM tenants"))
        assertEquals(
            "4",
            query(
                db,
                "SELECT count(*) FROM design_system_version_core_releases b JOIN core_releases r ON r.id=b.release_id WHERE r.version IN ('1.0.0','0.393.0-dev.0') AND b.selection_mode='pinned'",
            ),
        )
    }

    @Test
    fun `unexpected worker exception completes the operation with a safe error`() {
        val inserted = java.util.concurrent.atomic.AtomicBoolean()
        withService(initialize = { id ->
            inserted.set(
                TransactionManager.current().exec("SELECT count(*) FROM design_systems WHERE id='$id'") { row ->
                    row.next() && row.getInt(1) == 1
                } == true,
            )
            error("test-only failure after insert")
        }) { db ->
            registerCore()
            val response =
                api("POST", "/api/design-systems", """{"name":"broken","projectName":"web"}""", asynchronous = true)
            assertEquals(HttpStatusCode.Accepted, response.status)
            val state =
                awaitOperation(
                    java.net.URI("/api/design-systems").resolve(requireNotNull(response.headers["Location"])).path,
                )
            assertTrue(inserted.get(), "Worker reached the initializer after inserting the design system")
            assertEquals("failed", state.getValue("state").jsonPrimitive.content)
            assertEquals("500", state.getValue("status").jsonPrimitive.content)
            assertEquals("CREATION_FAILED", state.getValue("error").jsonObject.getValue("code").jsonPrimitive.content)
            assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
        }
    }

    @Test
    fun `duplicate seed dependencies and axes terminate queued creation`() {
        for ((file, reason) in listOf(
            "duplicate-web-dependency.json" to "Tabs → TabItem",
            "duplicate-web-axis.json" to "Size",
        )) {
            withService(webResource = file) { db ->
                registerCore("1.0.0")
                val response =
                    api("POST", "/api/design-systems", """{"name":"broken","projectName":"web"}""", asynchronous = true)
                assertEquals(HttpStatusCode.Accepted, response.status, response.bodyAsText())
                val status =
                    awaitOperation(
                        "/api/design-systems/" + requireNotNull(response.headers["Location"]).substringAfter("design-systems/"),
                    )
                assertEquals("failed", status.getValue("state").jsonPrimitive.content, status.toString())
                assertEquals("422", status.getValue("status").jsonPrimitive.content)
                val error = status.getValue("error").jsonObject
                assertEquals("WEB_SEED_INVALID", error.getValue("code").jsonPrimitive.content)
                assertTrue(reason in error.getValue("message").jsonPrimitive.content)
                assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
            }
        }
    }

    @Test
    fun `revoked writer cannot commit synchronous creation after seeding`() {
        lateinit var slotAvailable: () -> String
        var checked = false
        withService(role = { client ->
            assertEquals("verified-client", client)
            assertEquals("t", slotAvailable())
            checked = true
            "viewer"
        }) { db ->
            slotAvailable = { query(db, "SELECT pg_try_advisory_xact_lock(hashtextextended('ds-builder:compose-create', 0))") }
            registerCore("0.8.0")
            val result = api(
                "POST",
                "/api/design-systems",
                """{"name":"revoked","projectName":"web"}""",
                administrator = false,
                oauthClient = "verified-client",
            )
            assertEquals(HttpStatusCode.Forbidden, result.status, result.bodyAsText())
            assertTrue(checked)
            for (table in listOf("design_systems", "design_system_versions", "design_system_seed_dependencies")) {
                assertEquals("0", query(db, "SELECT count(*) FROM $table"))
            }
        }
    }

    @Test
    fun `Web seed dependency survives reopening the system when Core only describes endpoints`() = withService { db ->
        registerCore("0.8.0")
        val created = api("POST", "/api/design-systems", """{"name":"web-links","projectName":"web-links"}""")
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        val system = json(created.bodyAsText()).getValue("id").jsonPrimitive.content
        val tabs = query(db, "SELECT id FROM components WHERE platform='web' AND name='Tabs'")
        val item = query(db, "SELECT id FROM components WHERE platform='web' AND name='TabItem'")
        assertEquals(
            "0",
            query(
                db,
                "SELECT count(*) FROM core_release_component_dependencies WHERE parent_id='$tabs' AND child_id='$item'",
            ),
        )
        assertEquals(
            "1",
            query(
                db,
                """SELECT count(*) FROM design_system_seed_dependencies s
            JOIN component_deps d ON d.id=s.dependency_id JOIN design_system_versions v ON v.design_system_id=s.design_system_id
            WHERE v.status='baseline' AND s.design_system_id='$system' AND d.parent_id='$tabs' AND d.child_id='$item'""",
            ),
        )
        suspend fun checkSelection(selector: String) {
            val result = api("GET", "/api/design-systems/$system/component-deps?$selector")
            assertEquals(HttpStatusCode.OK, result.status, result.bodyAsText())
            val link = Json.parseToJsonElement(result.bodyAsText()).jsonArray.map { it.jsonObject }.single {
                it.getValue("parentId").jsonPrimitive.content == tabs && it.getValue("childId").jsonPrimitive.content == item
            }
            assertEquals("compose", link.getValue("type").jsonPrimitive.content)
            assertEquals("2", link.getValue("order").jsonPrimitive.content)
        }
        checkSelection("version=draft")
        val change = api("POST", "/api/design-systems/$system/tenants", """{"name":"release"}""")
        assertEquals(HttpStatusCode.Created, change.status, change.bodyAsText())
        val draft = json(api("GET", "/api/design-systems/$system").bodyAsText())
        val published = api(
            "POST",
            "/api/design-systems/$system/versions",
            """{"draftId":${draft.getValue(
                "draftId",
            )},"draftRevision":${draft.getValue("draftRevision")},"version":"1.0.0"}""",
        )
        assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
        checkSelection("version=1.0.0")
        checkSelection("version=draft")
        registerWebCore("0.394.1", transform = { component ->
            if (component.getValue("name").jsonPrimitive.content == "ButtonGroup") {
                JsonObject(
                    component + ("dependencies" to JsonArray(listOf(json("""{"component":"Button","type":"compose","order":5}""")))),
                )
            } else {
                component
            }
        })
        assertEquals(
            "reuse:compose:5",
            query(
                db,
                """SELECT s.type::text || ':' || rel.type::text || ':' || rel."order"
            FROM design_system_seed_dependencies s JOIN core_release_component_dependencies rel ON rel.dependency_id=s.dependency_id
            JOIN core_releases r ON r.id=rel.release_id JOIN components p ON p.id=rel.parent_id JOIN components c ON c.id=rel.child_id
            WHERE s.design_system_id='$system' AND r.version='0.394.1' AND p.name='ButtonGroup' AND c.name='Button'""",
            ),
        )
        checkLegacyReuse(db, system)
    }

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.checkLegacyReuse(db: IsolatedPostgresDatabase, system: String) {
        val dep =
            query(
                db,
                """SELECT d.id FROM component_deps d JOIN components p ON p.id=d.parent_id
            JOIN components c ON c.id=d.child_id WHERE p.platform='web' AND p.name='ButtonGroup' AND c.name='Button'""",
            )
        val draft =
            query(db, "SELECT id FROM design_system_versions WHERE design_system_id='$system' AND status='draft'")
        query(
            db,
            "DELETE FROM design_system_seed_dependencies WHERE design_system_id='$system' RETURNING dependency_id",
        )
        query(
            db,
            """UPDATE design_system_version_core_releases SET release_id=(SELECT id FROM core_releases WHERE version='0.394.1')
            WHERE version_id='$draft' AND platform='web' RETURNING release_id""",
        )
        suspend fun assertListed(type: String) {
            val response = api("GET", "/api/design-systems/$system/component-deps?version=draft")
            assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
            val only = Json.parseToJsonElement(response.bodyAsText()).jsonArray.map {
                it.jsonObject
            }.single { it.getValue("id").jsonPrimitive.content == dep }
            assertEquals(type, only.getValue("type").jsonPrimitive.content)
        }
        val appearance =
            query(
                db,
                """SELECT a.id FROM appearances a JOIN components c ON a.component_id=c.id
            WHERE a.design_system_id='$system' AND c.platform='web' AND c.name='Button' LIMIT 1""",
            )
        val ref = query(db, "INSERT INTO component_style_references(design_system_id) VALUES ('$system') RETURNING id")
        query(
            db,
            """INSERT INTO component_style_reference_revisions(component_style_reference_id, design_system_id, design_system_version_id,
                version_sequence_number, variation_property_value_id, target_appearance_id, reference)
            SELECT '$ref', '$system', v.id, v.sequence_number, value.id, '$appearance', 'Button'
            FROM design_system_versions v CROSS JOIN variation_property_values value JOIN appearances a ON a.id=value.appearance_id
            JOIN components c ON c.id=a.component_id WHERE v.id='$draft' AND a.design_system_id='$system'
                AND c.platform='web' AND c.name='ButtonGroup' LIMIT 1 RETURNING id""",
        )
        assertListed("compose")
        // До появления стартового пакета пара могла быть впервые зарегистрирована самим Core.
        query(db, "UPDATE component_deps SET type='compose' WHERE id='$dep' RETURNING id")
        assertListed("compose")
        val style =
            query(
                db,
                """SELECT s.id FROM styles s JOIN variations v ON s.variation_id=v.id JOIN components c ON v.component_id=c.id
            WHERE s.design_system_id='$system' AND c.platform='web' AND c.name='Button' LIMIT 1""",
            )
        val variation = query(db, "SELECT variation_id FROM styles WHERE id='$style'")
        val config = api(
            "POST",
            "/api/design-systems/$system/component-reuse-configs",
            """{"componentDepId":"$dep","appearanceId":"$appearance","variationId":"$variation","styleId":"$style"}""",
        )
        assertEquals(HttpStatusCode.Created, config.status, config.bodyAsText())
        assertListed("reuse")
        val database = Database.connect(
            db.jdbcUrl,
            user = db.username,
            password = db.password,
        )
        try {
            transaction(database) {
                runBlocking {
                    withCoreReadScope(UUID.fromString(system), UUID.fromString(draft)) {
                        val project = ProjectId(
                            query(db, "SELECT project_id FROM design_systems WHERE id='$system'"),
                        )
                        val saved = ExposedComponentDependencyRepository().findAccessible(
                            project,
                            true,
                            UUID.fromString(dep),
                        )
                        assertEquals("reuse", saved?.type?.wireValue)
                    }
                }
            }
        } finally {
            TransactionManager.closeAndUnregister(database)
        }
    }

    @Test
    fun `Web fallback pins both platforms in one asynchronous operation`() = withService { db ->
        registerCore("1.0.0")
        registerWebCore("0.394.0", missingComponent = "TabItem")
        val accepted =
            api(
                "POST",
                "/api/design-systems",
                """{"name":"web-fallback","projectName":"project"}""",
                asynchronous = true,
            )
        assertEquals(HttpStatusCode.Accepted, accepted.status, accepted.bodyAsText())
        val result =
            awaitOperation(
                "/api/design-systems/" + requireNotNull(accepted.headers["Location"]).substringAfter("design-systems/"),
            )
        assertEquals("succeeded", result.getValue("state").jsonPrimitive.content, result.toString())
        assertEquals(
            "4",
            query(
                db,
                "SELECT count(*) FROM design_system_version_core_releases b JOIN core_releases r ON r.id=b.release_id WHERE r.version IN ('0.393.0-dev.0', '1.0.0') AND b.selection_mode='pinned'",
            ),
        )
    }

    @Test
    fun `empty and exhausted Web channel leave no design system`() = withService(seedWeb = false) { db ->
        registerCore("1.0.0")
        registerWebCore("0.395.0", channel = "dev")
        val body = """{"name":"web-unavailable","projectName":"project"}"""
        val empty = api("POST", "/api/design-systems", body)
        assertEquals(HttpStatusCode.Conflict, empty.status, empty.bodyAsText())
        assertEquals("WEB_SEED_CORE_UNAVAILABLE", json(empty.bodyAsText()).getValue("code").jsonPrimitive.content)
        registerWebCore("0.394.0", missingComponent = "TabItem")
        val exhausted = api("POST", "/api/design-systems", body)
        assertEquals(HttpStatusCode.UnprocessableEntity, exhausted.status, exhausted.bodyAsText())
        val failure = json(exhausted.bodyAsText())
        assertEquals("WEB_SEED_NO_COMPATIBLE_CORE", failure.getValue("code").jsonPrimitive.content)
        assertTrue(failure.getValue("message").jsonPrimitive.content.contains("TabItem"))
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
    }

    @Test
    fun `async creation pins a compatible Core and exposes one result only to its creator`() = withService(
        seed = TEXT_COLOR_SEED,
    ) { db ->
        registerCore("1.0.0")
        registerCore("1.1.0") { properties ->
            properties.filterNot { it.getValue("name").jsonPrimitive.content == "textColor" }
        }
        val path = "/api/design-systems"
        val body = """{"name":"background","projectName":"project"}"""
        val key = UUID.randomUUID().toString()
        val accepted = api("POST", path, body, key, asynchronous = true)
        assertEquals(HttpStatusCode.Accepted, accepted.status, accepted.bodyAsText())
        val reference = requireNotNull(accepted.headers["Location"])
        val location = java.net.URI(path).resolve(reference).path
        assertEquals(
            "/api/projects/project${location.removePrefix("/api")}",
            java.net.URI("/api/projects/project/design-systems").resolve(reference).path,
        )
        assertEquals(reference, api("POST", path, body, key, asynchronous = true).headers["Location"])
        assertEquals(
            HttpStatusCode.Conflict,
            api("POST", path, body.replace("background", "changed"), key, asynchronous = true).status,
        )
        assertEquals(HttpStatusCode.Conflict, api("POST", path, body.replace("background", "changed"), key).status)
        assertEquals(HttpStatusCode.NotFound, api("GET", location, user = "other").status)
        assertEquals(HttpStatusCode.NotFound, api("GET", location, project = "other-project").status)
        assertEquals(HttpStatusCode.Forbidden, api("GET", location, administrator = false, role = "viewer").status)
        val result = awaitOperation(location)
        assertEquals("succeeded", result.getValue("state").jsonPrimitive.content, result.toString())
        assertEquals(result.getValue("system"), json(api("POST", path, body, key).bodyAsText()))
        assertEquals("1", query(db, "SELECT count(*) FROM design_systems"))
        assertEquals(
            "2",
            query(
                db,
                "SELECT count(*) FROM design_system_version_core_releases " +
                    "WHERE release_id=(SELECT id FROM core_releases WHERE version='1.0.0')",
            ),
        )
    }

    @Test
    fun `synchronous and queued requests respect the same import slot`() = withService { db ->
        registerCore()
        val path = "/api/design-systems"
        kotlinx.coroutines.coroutineScope {
            DriverManager.getConnection(db.jdbcUrl, db.username, db.password).use { holder ->
                holder.autoCommit = false
                holder.createStatement().use {
                    it.execute("SELECT pg_advisory_xact_lock(hashtextextended('ds-builder:compose-create', 0))")
                }
                val sync = async(kotlinx.coroutines.Dispatchers.IO) {
                    api("POST", path, """{"name":"sync","projectName":"project"}""")
                }
                val queued = api("POST", path, """{"name":"queued","projectName":"project"}""", asynchronous = true)
                assertEquals(HttpStatusCode.Accepted, queued.status)
                val location = java.net.URI(path).resolve(requireNotNull(queued.headers["Location"])).path
                kotlinx.coroutines.withTimeout(15_000L) {
                    while (query(db, "SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND wait_event='advisory' AND query LIKE '%ds-builder:compose-create%'") == "0") {
                        kotlinx.coroutines.delay(100)
                    }
                }
                assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
                kotlinx.coroutines.withTimeout(10_000L) {
                    while (query(db, "SELECT count(*) FROM design_system_creation_operations WHERE owner IS NULL AND lease_until IS NOT NULL AND state='pending'") == "0") {
                        kotlinx.coroutines.delay(100)
                    }
                }
                holder.rollback()
                assertEquals(HttpStatusCode.Created, sync.await().status)
                assertEquals("succeeded", awaitOperation(location).getValue("state").jsonPrimitive.content)
                assertEquals("2", query(db, "SELECT count(*) FROM design_systems"))
            }
        }
    }

    @Test
    fun `worker resumes Web only after lease expiry without Compose Core`() = withService { db ->
        val id = UUID.randomUUID()
        val command = com.dsbuilder.ds.designsystems.application.CreateDesignSystem("resumed-web", "project", null)
        val platforms = com.dsbuilder.ds.core.application.SeedPlatforms(compose = false)
        val hash = com.dsbuilder.ds.core.application.RequestHash.canonical(command to platforms)
        query(
            db,
            """INSERT INTO design_system_creation_operations
                (id, project_id, actor_id, is_admin, request_key, request_hash, name, project_name, channel,
                 state, owner, lease_until, seed_compose, seed_web)
                VALUES ('$id', 'project', 'admin', true, '$id', '$hash', 'resumed-web', 'project', 'stable',
                    'running', gen_random_uuid(), now() - interval '1 minute', false, true) RETURNING id""",
        )
        val state = awaitOperation("/api/design-systems/creation-operations/$id")
        assertEquals("succeeded", state.getValue("state").jsonPrimitive.content, state.toString())
        assertEquals(
            "web,web",
            query(db, "SELECT string_agg(platform::text, ',') FROM design_system_version_core_releases"),
        )
        assertEquals(
            "web",
            query(
                db,
                """SELECT string_agg(DISTINCT c.platform::text, ',') FROM styles s
                   JOIN variations v ON s.variation_id=v.id JOIN components c ON v.component_id=c.id""",
            ),
        )
    }

    @Test
    fun `worker resumes an expired lease in its original channel after the default changes`() = withService { db ->
        registerCore("1.0.0", "stable")
        registerCore("2.0.0", "dev")
        registerCore("3.0.0", "stable")
        val id = UUID.randomUUID()
        val command = com.dsbuilder.ds.designsystems.application.CreateDesignSystem("resumed", "project", null)
        val hash = com.dsbuilder.ds.core.application.RequestHash.canonical(command)
        query(
            db,
            """INSERT INTO design_system_creation_operations
                (id, project_id, actor_id, is_admin, request_key, request_hash, name, project_name, channel, state, owner, lease_until, candidate_id)
                VALUES ('$id', 'project', 'admin', true, '$id', '$hash', 'resumed', 'project', 'stable',
                    'running', gen_random_uuid(), now() - interval '1 minute', (SELECT id FROM core_releases WHERE version='1.0.0')) RETURNING id""",
        )
        val state = awaitOperation("/api/design-systems/creation-operations/$id")
        assertEquals("succeeded", state.getValue("state").jsonPrimitive.content, state.toString())
        assertEquals(
            "2",
            query(
                db,
                "SELECT count(*) FROM design_system_version_core_releases b JOIN core_releases r ON r.id=b.release_id WHERE r.channel='stable' AND r.version='1.0.0'",
            ),
        )
    }

    @Test
    fun `sync replay of a reserved async request cannot bypass revoked rights`() {
        val authorize = java.util.concurrent.CountDownLatch(1)
        withService(role = {
            check(authorize.await(30, java.util.concurrent.TimeUnit.SECONDS))
            null
        }) { db ->
            val path = "/api/design-systems"
            val command = """{"name":"reserved","projectName":"project"}"""
            val key = UUID.randomUUID().toString()
            val accepted = api("POST", path, command, key, asynchronous = true)
            val reference = requireNotNull(accepted.headers["Location"])
            try {
                val replay = api("POST", path, command, key)
                assertEquals(HttpStatusCode.Accepted, replay.status, replay.bodyAsText())
                assertEquals(reference, replay.headers["Location"])
                assertEquals(json(accepted.bodyAsText()).getValue("id"), json(replay.bodyAsText()).getValue("id"))
            } finally {
                authorize.countDown()
            }
            val result = awaitOperation(java.net.URI(path).resolve(reference).path)
            assertEquals(403, result.getValue("status").jsonPrimitive.content.toInt())
            assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
        }
    }

    @Test
    fun `revocation during import rolls back the system and records a terminal denial`() {
        val checks = java.util.concurrent.atomic.AtomicInteger()
        withService(
            role = { client -> if (client == "builder" && checks.incrementAndGet() == 1) "owner" else null },
        ) { db ->
            registerCore()
            val accepted = api(
                "POST",
                "/api/design-systems",
                """{"name":"revoked","projectName":"project"}""",
                asynchronous = true,
                oauthClient = "builder",
            )
            val state =
                awaitOperation(
                    java.net.URI("/api/design-systems").resolve(requireNotNull(accepted.headers["Location"])).path,
                )
            assertEquals(2, checks.get())
            assertEquals(403, state.getValue("status").jsonPrimitive.content.toInt())
            assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
        }
    }

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.awaitOperation(location: String): JsonObject =
        kotlinx.coroutines.withTimeout(240_000L) {
            var state = json(api("GET", location).bodyAsText())
            while (state.getValue("state").jsonPrimitive.content in setOf("pending", "running")) {
                kotlinx.coroutines.delay(300)
                state = json(api("GET", location).bodyAsText())
            }
            state
        }

    @Test
    fun `options use the write permission and an isolated import before explicit selection`() = withService(
        seed = TEXT_COLOR_SEED,
    ) { db ->
        val options = "/api/design-systems/compose-core-options"
        assertEquals(HttpStatusCode.Forbidden, api("GET", options, administrator = false, role = "viewer").status)
        assertEquals(HttpStatusCode.Conflict, api("GET", options).status)
        registerCore("1.0.0")
        registerCore("1.1.0") { properties ->
            properties.filterNot { it.getValue("name").jsonPrimitive.content == "textColor" }
        }
        registerCore("2.0.0", channel = "stable")
        DriverManager.getConnection(db.jdbcUrl, db.username, db.password).use { other ->
            other.autoCommit = false
            other.createStatement().use {
                it.execute("SELECT pg_advisory_xact_lock(hashtextextended('ds-builder:compose-seed-probe', 0))")
            }
            val busy = api("GET", options)
            assertEquals(HttpStatusCode.Conflict, busy.status)
            assertEquals("COMPOSE_SEED_PROBE_BUSY", json(busy.bodyAsText()).getValue("code").jsonPrimitive.content)
        }
        val response = api("GET", options, administrator = false)
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val first = json(response.bodyAsText())
        assertEquals(0, first.getValue("releases").jsonArray.size)
        val cursor = first.getValue("nextCursor").jsonPrimitive.content
        val second = api("GET", "$options?cursor=$cursor")
        assertEquals(HttpStatusCode.OK, second.status, second.bodyAsText())
        val release = json(second.bodyAsText()).getValue("releases").jsonArray.single().jsonObject
        assertEquals("1.0.0", release.getValue("version").jsonPrimitive.content)
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
        val selected = release.getValue("id").jsonPrimitive.content
        fun body(id: String) = """{"name":"choice","projectName":"project","composeCoreReleaseId":"$id"}"""
        val wrong = query(db, "SELECT id FROM core_releases WHERE version='2.0.0'")
        for (id in listOf(wrong, UUID.randomUUID().toString())) {
            val rejected = api("POST", "/api/design-systems", body(id))
            assertEquals(HttpStatusCode.Conflict, rejected.status)
            assertEquals(
                "COMPOSE_SEED_RELEASE_UNAVAILABLE",
                json(rejected.bodyAsText()).getValue("code").jsonPrimitive.content,
            )
        }
        val incompatible = api("POST", "/api/design-systems", body(cursor))
        assertEquals(HttpStatusCode.UnprocessableEntity, incompatible.status)
        val diagnostic = json(incompatible.bodyAsText())
        assertEquals("COMPOSE_SEED_CORE_INCOMPATIBLE", diagnostic.getValue("code").jsonPrimitive.content)
        assertEquals("1.1.0", diagnostic.getValue("details").jsonObject.getValue("version").jsonPrimitive.content)
        assertTrue("textColor" in diagnostic.getValue("message").jsonPrimitive.content)
        assertTrue("nextCursor" !in diagnostic.getValue("details").jsonObject)
        val key = UUID.randomUUID().toString()
        val accepted = api("POST", "/api/design-systems", body(selected), key)
        assertEquals(HttpStatusCode.Created, accepted.status, accepted.bodyAsText())
        assertEquals(accepted.bodyAsText(), api("POST", "/api/design-systems", body(selected), key).bodyAsText())
        assertEquals(HttpStatusCode.Conflict, api("POST", "/api/design-systems", body(cursor), key).status)
        assertEquals("1", query(db, "SELECT count(*) FROM design_systems"))
        assertEquals(
            "2",
            query(db, "SELECT count(*) FROM design_system_version_core_releases WHERE release_id='$selected'"),
        )
    }

    @Test
    fun `missing channel Core rejects create and rolls back all initial data`() = withService { db ->
        registerCore("1.0.0", channel = "stable")
        val response = api("POST", "/api/design-systems", """{"name":"missing","projectName":"missing"}""")
        assertEquals(HttpStatusCode.Conflict, response.status, response.bodyAsText())
        assertEquals(
            "COMPOSE_SEED_CORE_UNAVAILABLE",
            json(response.bodyAsText()).getValue("code").jsonPrimitive.content,
        )
        for (table in listOf("design_systems", "design_system_versions", "tokens", "appearances")) {
            assertEquals("0", query(db, "SELECT count(*) FROM $table"))
        }
    }

    @Test
    fun `new system receives full Compose baseline and latest channel Core without manual import`() = withService { db ->
        registerCore("0.9.0")
        registerCore("0.8.0")
        registerCore("0.99.0", channel = "stable")
        query(
            db,
            """INSERT INTO core_releases (library_id, platform, version, normalized_meta, provenance, channel)
               VALUES ('migration-snapshot', 'compose', 'snapshot', '{}', 'migration-snapshot', 'dev') RETURNING id""",
        )
        val key = UUID.randomUUID().toString()
        val body = """{"name":"compose","projectName":"compose"}"""
        // По одному пакетному чтению проверяют совместимость записанных сочетаний Compose и Web (RatingInput).
        val response = QueryCounter.withMemberReads(2) {
            api("POST", "/api/design-systems", body, key, administrator = false)
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        val system = json(response.bodyAsText()).getValue("id").jsonPrimitive.content
        registerCore("0.10.0")
        assertEquals(
            response.bodyAsText(),
            api("POST", "/api/design-systems", body, key, administrator = false).bodyAsText(),
        )
        assertEquals(
            "144",
            query(
                db,
                "SELECT count(*) FROM appearances a JOIN components c ON c.id=a.component_id WHERE c.platform='compose'",
            ),
        )
        assertEquals(
            "74",
            query(
                db,
                "SELECT count(DISTINCT a.component_id) FROM appearances a JOIN components c ON c.id=a.component_id WHERE c.platform='compose'",
            ),
        )
        assertTrue(
            query(db, "SELECT count(*) FROM appearances a JOIN components c ON c.id=a.component_id WHERE c.platform='web'").toInt() > 0,
        )
        assertEquals("0", query(db, "SELECT count(*) FROM appearance_revisions WHERE version_sequence_number <> 0"))
        assertEquals("0", query(db, "SELECT count(*) FROM entity_edit_states"))
        assertEquals("[]", api("GET", "/api/design-systems/$system/changes").bodyAsText())
        assertEquals(
            "2",
            query(
                db,
                "SELECT count(*) FROM design_system_version_core_releases b JOIN core_releases r ON r.id=b.release_id WHERE r.platform='compose' AND r.version='0.8.0' AND b.selection_mode='pinned'",
            ),
        )
        val export =
            api(
                "POST",
                "/api/design-systems/$system/component-config/export?version=draft",
                """{"platform":"compose"}""",
            )
        assertEquals(HttpStatusCode.OK, export.status, export.bodyAsText())
        val exported = json(export.bodyAsText())
        assertEquals(144, exported.getValue("components").jsonArray.size)
        val oldCount = query(db, "SELECT count(*) FROM appearances")
        for (name in listOf("first", "second")) {
            val theme = api("POST", "/api/design-systems/$system/tenants", """{"name":"$name"}""")
            assertEquals(HttpStatusCode.Created, theme.status, theme.bodyAsText())
        }
        assertEquals(oldCount, query(db, "SELECT count(*) FROM appearances"))
        // Повторный штатный импорт этого же ресурса не должен менять конфигурации.
        val resource = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/compose-component-seeds.json"))
            .bufferedReader().use { json(it.readText()) }
        val beforeMembers = memberFingerprint(db, system)
        val imported = QueryCounter.withMemberReads(1) {
            api(
                "POST",
                "/api/design-systems/$system/component-config/import",
                """{"platform":"compose","meta":{"name":"equivalence"},"dryRun":false,"components":${resource.getValue(
                    "components",
                )}}""",
            )
        }
        assertEquals(beforeMembers, memberFingerprint(db, system))
        assertEquals(HttpStatusCode.OK, imported.status, imported.bodyAsText())
        assertEquals("144", json(imported.bodyAsText()).getValue("unchanged").jsonPrimitive.content)
        assertEquals("0", json(imported.bodyAsText()).getValue("updated").jsonPrimitive.content)
    }

    @Test
    fun `automatic selection skips incompatible releases and replays the pinned result`() = withService { db ->
        registerCore("1.0.0")
        for (version in listOf("1.1.0", "1.2.0")) {
            registerCore(version) { properties ->
                properties.filterNot { it.getValue("name").jsonPrimitive.content == "textColor" }
            }
        }
        val key = UUID.randomUUID().toString()
        val body = """{"name":"retry","projectName":"retry"}"""
        val created = api("POST", "/api/design-systems", body, key)
        assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
        assertEquals(created.bodyAsText(), api("POST", "/api/design-systems", body, key).bodyAsText())
        val resumed = api("POST", "/api/design-systems", body, key, asynchronous = true)
        assertEquals(HttpStatusCode.Accepted, resumed.status, resumed.bodyAsText())
        assertEquals(json(created.bodyAsText()), json(resumed.bodyAsText()).getValue("system"))
        assertEquals("1", query(db, "SELECT count(*) FROM design_systems"))
        assertEquals(
            "2",
            query(
                db,
                "SELECT count(*) FROM design_system_version_core_releases " +
                    "WHERE release_id=(SELECT id FROM core_releases WHERE version='1.0.0')",
            ),
        )
    }

    @Test
    fun `incompatible nested target reports the reference and rolls back`() = withService { db ->
        registerCore { properties ->
            properties.map { property ->
                if (property.getValue("name").jsonPrimitive.content == "editableStyle") {
                    JsonObject(property + ("componentTargets" to JsonArray(listOf(JsonPrimitive("Avatar")))))
                } else {
                    property
                }
            }
        }
        val response = api("POST", "/api/design-systems", """{"name":"target","projectName":"target"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, response.status, response.bodyAsText())
        val message = json(response.bodyAsText()).getValue("message").jsonPrimitive.content
        assertTrue("editable" in message && "target" in message, message)
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
    }

    @Test
    fun `state removed from property support rolls back even if component still declares it`() = withService { db ->
        registerCore { properties ->
            properties.map { property ->
                if (property.getValue("name").jsonPrimitive.content == "messageBackground") {
                    val support = property.getValue("stateSupport").jsonObject
                    val states = support.getValue(
                        "states",
                    ).jsonArray.filterNot { it.jsonPrimitive.content == "in-edit" }
                    JsonObject(property + ("stateSupport" to JsonObject(support + ("states" to JsonArray(states)))))
                } else {
                    property
                }
            }
        }
        val response = api("POST", "/api/design-systems", """{"name":"states","projectName":"states"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, response.status, response.bodyAsText())
        val message = json(response.bodyAsText()).getValue("message").jsonPrimitive.content
        assertTrue(listOf("CORE_STATE_SET_UNSUPPORTED", "messageBackground", "in-edit").all(message::contains), message)
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
    }

    @Test
    fun `removed component state identifies the offending style and property`() = withService { db ->
        registerCore(withoutState = "in-edit") { properties ->
            properties.map { property ->
                val support = property["stateSupport"]?.jsonObject ?: return@map property
                val states = support.getValue("states").jsonArray.filterNot { it.jsonPrimitive.content == "in-edit" }
                JsonObject(property + ("stateSupport" to JsonObject(support + ("states" to JsonArray(states)))))
            }
        }
        val response = api("POST", "/api/design-systems", """{"name":"removed-state","projectName":"project"}""")
        assertEquals(HttpStatusCode.UnprocessableEntity, response.status, response.bodyAsText())
        val result = json(response.bodyAsText())
        assertEquals("COMPOSE_SEED_NO_COMPATIBLE_CORE", result.getValue("code").jsonPrimitive.content)
        val message = result.getValue("message").jsonPrimitive.content
        assertTrue(listOf("AiUserMessage/", "in-edit", "messageBackground").all(message::contains), message)
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
    }

    @Test
    fun `broken starter package rejects both options and creation`() {
        IsolatedPostgresDatabase.create().use { db ->
            val core = """"core":{"libraryId":"uikit-compose","platform":"compose"}"""
            for (resource in listOf("{$core}", """{$core,"components":[]}""", """{$core,"components":[{}]}""")) {
                integrationTestApplication(db) {
                    application {
                        module(configuration(db), dependencyOverrides = seedOverrides(resource))
                    }
                    registerWebCore()
                    val path = "/api/design-systems"
                    val options = api("GET", "$path/compose-core-options")
                    val create = api("POST", path, """{"name":"broken","projectName":"project"}""")
                    for (response in listOf(options, create)) {
                        assertEquals(HttpStatusCode.UnprocessableEntity, response.status, response.bodyAsText())
                        val result = json(response.bodyAsText())
                        assertEquals("COMPOSE_SEED_INVALID", result.getValue("code").jsonPrimitive.content)
                        assertTrue("components" in result.getValue("message").jsonPrimitive.content)
                    }
                    assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
                }
            }
        }
    }

    @Test
    fun `existing Web system and its theme are preserved when Compose seeding is deployed`() {
        IsolatedPostgresDatabase.create().use { db ->
            ComponentSeedFixture.seed(db.jdbcUrl, db.username, db.password)
            lateinit var system: String
            lateinit var tenant: String
            lateinit var beforeValues: String
            lateinit var beforeStyles: String
            integrationTestApplication(db) {
                application { partialCatalogModule(configuration(db)) }
                val created = api("POST", "/api/design-systems", """{"name":"existing","projectName":"existing"}""")
                assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
                system = json(created.bodyAsText()).getValue("id").jsonPrimitive.content
                val theme = api("POST", "/api/design-systems/$system/tenants", """{"name":"existing-theme"}""")
                assertEquals(HttpStatusCode.Created, theme.status, theme.bodyAsText())
                tenant = json(theme.bodyAsText()).getValue("id").jsonPrimitive.content
                beforeValues = valuesById(
                    api("GET", "/api/design-systems/$system/tenants/$tenant/token-values").bodyAsText(),
                )
                beforeStyles = query(db, "SELECT count(*) FROM appearances WHERE design_system_id='$system'")
            }
            integrationTestApplication(db) {
                application { module(configuration(db)) }
                registerCore()
                val theme = api("POST", "/api/design-systems/$system/tenants", """{"name":"second-theme"}""")
                assertEquals(HttpStatusCode.Created, theme.status, theme.bodyAsText())
                assertEquals(
                    beforeValues,
                    valuesById(api("GET", "/api/design-systems/$system/tenants/$tenant/token-values").bodyAsText()),
                )
                assertEquals(
                    beforeStyles,
                    query(db, "SELECT count(*) FROM appearances WHERE design_system_id='$system'"),
                )
                assertEquals(
                    "0",
                    query(
                        db,
                        "SELECT count(*) FROM appearances a JOIN components c ON c.id=a.component_id WHERE a.design_system_id='$system' AND c.platform='compose'",
                    ),
                )
                assertEquals(
                    "0",
                    query(
                        db,
                        "SELECT count(*) FROM design_system_version_core_releases b JOIN design_system_versions v ON v.id=b.version_id WHERE v.design_system_id='$system'",
                    ),
                )
            }
        }
    }

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.registerWebCore(
        version: String = "0.393.0-dev.0",
        channel: String = "stable",
        missingComponent: String? = null,
        transform: (JsonObject) -> JsonObject = { it },
    ) {
        val input = requireNotNull(javaClass.getResourceAsStream("/web-seed/core-import.json.gz"))
        val source = java.util.zip.GZIPInputStream(input).bufferedReader().use { json(it.readText()) }
        val components = source.getValue("components").jsonArray.filterNot {
            it.jsonObject.getValue("name").jsonPrimitive.content == missingComponent
        }.map { transform(it.jsonObject) }
        val body = JsonObject(
            source + mapOf(
                "channel" to JsonPrimitive(channel),
                "coreRelease" to JsonObject(source.getValue("coreRelease").jsonObject + ("version" to JsonPrimitive(version))),
                "components" to JsonArray(components),
            ),
        ).toString()
        val response = api("POST", "/api/admin/component-config/import-api-meta", body)
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.registerCore(
        version: String? = null,
        channel: String = "dev",
        withoutState: String? = null,
        aiProperties: (List<JsonObject>) -> List<JsonObject> = { it },
    ) {
        val source = requireNotNull(javaClass.getResourceAsStream("/compose-seed/core-import.json"))
            .bufferedReader().use { json(it.readText()) }
        val body = JsonObject(
            source + mapOf(
                "channel" to JsonPrimitive(channel),
                "coreRelease" to JsonObject(
                    source.getValue("coreRelease").jsonObject.let {
                        if (version == null) it else it + ("version" to JsonPrimitive(version))
                    },
                ),
                "components" to kotlinx.serialization.json.JsonArray(
                    source.getValue("components").jsonArray.map {
                        val component = it.jsonObject
                        if (component.getValue("name").jsonPrimitive.content == "AiUserMessage") {
                            val properties = component.getValue("properties").jsonArray.map { it.jsonObject }
                            val states = component.getValue("states").jsonArray.filterNot {
                                it.jsonPrimitive.content == withoutState
                            }
                            JsonObject(component + mapOf("states" to JsonArray(states), "properties" to JsonArray(aiProperties(properties))))
                        } else {
                            component
                        }
                    },
                ),
            ),
        ).toString()
        val response = api("POST", "/api/admin/component-config/import-api-meta", body)
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
    }

    /** Идентификаторы всех редакций меняются даже при замене с тем же значением и тем же UUID участника. */
    private fun memberFingerprint(db: IsolatedPostgresDatabase, system: String): String = query(
        db,
        "SELECT md5(string_agg(id::text || style_combination_member_id::text, ',' ORDER BY id)) " +
            "FROM style_combination_member_revisions WHERE design_system_id='$system'",
    )

    private fun json(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.checkPublicationWithoutCore(root: String) {
        val draft = json(api("GET", root).bodyAsText())
        val draftId = draft.getValue("draftId")
        val revision = draft.getValue("draftRevision")
        val published = api(
            "POST",
            "$root/versions",
            """{"draftId":$draftId,"draftRevision":$revision,"version":"1.0.0"}""",
        )
        assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
        for (version in listOf("1.0.0", "draft")) {
            val themes = api("GET", "$root/tenants?version=$version")
            assertEquals(HttpStatusCode.OK, themes.status, themes.bodyAsText())
            val theme = Json.parseToJsonElement(themes.bodyAsText()).jsonArray.single().jsonObject
            assertEquals("first", theme.getValue("name").jsonPrimitive.content)
            for (platform in listOf("compose", "web")) {
                val preview = api("GET", "$root/preview/$platform?version=$version")
                assertEquals(HttpStatusCode.Conflict, preview.status, preview.bodyAsText())
                assertEquals(
                    "CORE_SELECTION_REQUIRED",
                    json(preview.bodyAsText()).getValue("code").jsonPrimitive.content,
                )
            }
        }
    }

    // Порядок значений темы в ответе не задан и меняется вместе с планом запроса после пересбора статистики.
    private fun valuesById(raw: String): String =
        JsonArray(
            Json.parseToJsonElement(raw).jsonArray.sortedBy { it.jsonObject.getValue("id").jsonPrimitive.content },
        )
            .toString()

    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.api(
        method: String,
        path: String,
        body: String? = null,
        key: String = UUID.randomUUID().toString(),
        administrator: Boolean = true,
        role: String = "owner",
        asynchronous: Boolean = false,
        user: String = "admin",
        project: String = "project",
        oauthClient: String? = null,
    ) =
        client.request(path) {
            this.method = HttpMethod.parse(method)
            header("X-Actor-Type", "user")
            header("X-User-Id", user)
            oauthClient?.let { header("X-Verified-OAuth-Client", it) }
            if (asynchronous) header("Prefer", "respond-async")
            header("X-System-Admin", administrator.toString())
            header("X-Project-Id", project)
            header("X-Project-Role", role)
            if (method != "GET") header("Idempotency-Key", key)
            contentType(ContentType.Application.Json)
            if (body != null) setBody(body)
        }
    private fun query(db: IsolatedPostgresDatabase, sql: String): String =
        DriverManager.getConnection(db.jdbcUrl, db.username, db.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use {
                    it.next()
                    it.getString(1)
                }
            }
        }
    private fun configuration(db: IsolatedPostgresDatabase) = DsServiceConfiguration(
        port = 0, databaseUrl = db.jdbcUrl, databaseUser = db.username,
        databasePassword = db.password, databasePoolSize = 4, databaseConnectionTimeoutMs = 5000,
        composeSeedCoreChannel = "dev", authorizationPolicyPath = null, runFlyway = true, adoptExistingSchema = false, expectedSchemaFingerprint = null,
    )

    private fun seedOverrides(resource: String) = listOf(
        org.koin.dsl.module { single { ComposeComponentSeedResource { resource } } },
    )

    private fun withService(
        seed: String? = null,
        seedWeb: Boolean = true,
        initialize: ((UUID) -> Unit)? = null,
        webResource: String? = null,
        role: (String?) -> String? = { "owner" },
        block: suspend io.ktor.server.testing.ApplicationTestBuilder.(IsolatedPostgresDatabase) -> Unit,
    ) {
        IsolatedPostgresDatabase.create().use { db ->
            integrationTestApplication(db) {
                application {
                    module(
                        configuration(db),
                        dependencyOverrides = seed?.let(::seedOverrides).orEmpty() + org.koin.dsl.module {
                            if (initialize != null) {
                                single<com.dsbuilder.ds.core.application.DesignSystemComponentInitializer> {
                                    object : com.dsbuilder.ds.core.application.DesignSystemComponentInitializer {
                                        override suspend fun initialize(
                                            designSystemId: UUID,
                                            composeReleaseId: UUID?,
                                            channel: String?,
                                        ) {
                                            initialize.invoke(designSystemId)
                                        }
                                    }
                                }
                            }
                            if (webResource != null) {
                                single {
                                    GeneratedDesignSystemComponentInitializer(webResource)
                                }
                            }

                            single<com.dsbuilder.ds.designsystems.application.CreationProjectRole> {
                                com.dsbuilder.ds.designsystems.application.CreationProjectRole { _, _, _, client -> role(client) }
                            }
                        },
                    )
                }
                if (seedWeb) registerWebCore()
                block(db)
            }
        }
    }
}

private const val TEXT_COLOR_SEED = """{
            "core":{"libraryId":"uikit-compose","platform":"compose"},
            "components":[{"componentName":"ai-user-message","styleName":"ai-user-message",
                "config":{"invariants":{"textColor":{"type":"color","default":"text.default.primary"}}}}]
        }"""
