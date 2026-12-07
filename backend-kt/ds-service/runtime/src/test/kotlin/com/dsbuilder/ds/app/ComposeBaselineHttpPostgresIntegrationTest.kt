@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import com.dsbuilder.ds.components.data.ComposeComponentSeedResource
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Проверяет production-создание с полным настоящим Core и отсутствие частичного результата при отказе. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class ComposeBaselineHttpPostgresIntegrationTest {
    @Test
    fun `options use the write permission and an isolated import before explicit selection`() = withService(
        seed = """{
            "core":{"libraryId":"uikit-compose","platform":"compose"},
            "components":[{"componentName":"ai-user-message","styleName":"ai-user-message",
                "config":{"invariants":{"textColor":{"type":"color","default":"text.default.primary"}}}}]
        }""",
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
        ComponentSeedFixture.seed(db.jdbcUrl, db.username, db.password)
        val key = UUID.randomUUID().toString()
        val body = """{"name":"compose","projectName":"compose"}"""
        val response = QueryCounter.withMemberReads(0) {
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
    fun `unresolved seed target rolls back without storing the failed create key`() = withService { db ->
        registerCore()
        registerCore("0.99.1") { properties ->
            properties.filterNot { it.getValue("name").jsonPrimitive.content == "textColor" }
        }
        val key = UUID.randomUUID().toString()
        val body = """{"name":"retry","projectName":"retry"}"""
        val failed = api("POST", "/api/design-systems", body, key)
        assertEquals(HttpStatusCode.UnprocessableEntity, failed.status, failed.bodyAsText())
        assertEquals(
            query(db, "SELECT id FROM core_releases WHERE version='0.99.1'"),
            json(failed.bodyAsText()).getValue("details").jsonObject.getValue("nextCursor").jsonPrimitive.content,
        )
        assertTrue(failed.bodyAsText().contains("0.99.1"), failed.bodyAsText())
        assertTrue(failed.bodyAsText().contains("textColor"), failed.bodyAsText())
        assertEquals(
            "COMPOSE_SEED_CORE_INCOMPATIBLE",
            json(failed.bodyAsText()).getValue("error").jsonPrimitive.content,
        )
        for (table in listOf("design_systems", "design_system_versions", "tokens", "appearances")) {
            assertEquals("0", query(db, "SELECT count(*) FROM $table"))
        }
        assertEquals("0", query(db, "SELECT count(*) FROM idempotent_requests WHERE idempotency_key='$key'"))
        val repeated = api("POST", "/api/design-systems", body, key)
        assertEquals(HttpStatusCode.UnprocessableEntity, repeated.status, repeated.bodyAsText())
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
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
        assertEquals("COMPOSE_SEED_CORE_INCOMPATIBLE", result.getValue("code").jsonPrimitive.content)
        val message = result.getValue("message").jsonPrimitive.content
        assertTrue(listOf("AiUserMessage/", "in-edit", "messageBackground").all(message::contains), message)
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
    }

    @Test
    fun `broken starter package rejects both options and creation`() {
        IsolatedPostgresDatabase.create().use { db ->
            val core = """"core":{"libraryId":"uikit-compose","platform":"compose"}"""
            for (resource in listOf("{$core}", """{$core,"components":[]}""", """{$core,"components":[{}]}""")) {
                integrationTestApplication {
                    application {
                        module(configuration(db), dependencyOverrides = seedOverrides(resource))
                    }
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
            integrationTestApplication {
                application { partialCatalogModule(configuration(db)) }
                val created = api("POST", "/api/design-systems", """{"name":"existing","projectName":"existing"}""")
                assertEquals(HttpStatusCode.Created, created.status, created.bodyAsText())
                system = json(created.bodyAsText()).getValue("id").jsonPrimitive.content
                val theme = api("POST", "/api/design-systems/$system/tenants", """{"name":"existing-theme"}""")
                assertEquals(HttpStatusCode.Created, theme.status, theme.bodyAsText())
                tenant = json(theme.bodyAsText()).getValue("id").jsonPrimitive.content
                beforeValues = api("GET", "/api/design-systems/$system/tenants/$tenant/token-values").bodyAsText()
                beforeStyles = query(db, "SELECT count(*) FROM appearances WHERE design_system_id='$system'")
            }
            integrationTestApplication {
                application { module(configuration(db)) }
                registerCore()
                val theme = api("POST", "/api/design-systems/$system/tenants", """{"name":"second-theme"}""")
                assertEquals(HttpStatusCode.Created, theme.status, theme.bodyAsText())
                assertEquals(
                    beforeValues,
                    api("GET", "/api/design-systems/$system/tenants/$tenant/token-values").bodyAsText(),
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
    private suspend fun io.ktor.server.testing.ApplicationTestBuilder.api(
        method: String,
        path: String,
        body: String? = null,
        key: String = UUID.randomUUID().toString(),
        administrator: Boolean = true,
        role: String = "owner",
    ) =
        client.request(path) {
            this.method = HttpMethod.parse(method)
            header("X-Actor-Type", "user")
            header("X-User-Id", "admin")
            header("X-System-Admin", administrator.toString())
            header("X-Project-Id", "project")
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
        block: suspend io.ktor.server.testing.ApplicationTestBuilder.(IsolatedPostgresDatabase) -> Unit,
    ) {
        IsolatedPostgresDatabase.create().use { db ->
            integrationTestApplication {
                application { module(configuration(db), dependencyOverrides = seed?.let(::seedOverrides).orEmpty()) }
                block(db)
            }
        }
    }
}
