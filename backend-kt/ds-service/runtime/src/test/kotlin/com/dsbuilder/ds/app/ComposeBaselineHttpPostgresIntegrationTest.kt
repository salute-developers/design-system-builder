@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.app

import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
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
    fun `missing pinned Core rejects create and rolls back all initial data`() = withService { db ->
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
    fun `new system receives full Compose baseline and exact Core without manual import`() = withService { db ->
        registerCore()
        registerCore("0.58.0")
        ComponentSeedFixture.seed(db.jdbcUrl, db.username, db.password)
        val key = UUID.randomUUID().toString()
        val body = """{"name":"compose","projectName":"compose"}"""
        val response = QueryCounter.withMemberReads(0) {
            api("POST", "/api/design-systems", body, key, administrator = false)
        }
        assertEquals(HttpStatusCode.Created, response.status, response.bodyAsText())
        val system = json(response.bodyAsText()).getValue("id").jsonPrimitive.content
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
                "SELECT count(*) FROM design_system_version_core_releases b JOIN core_releases r ON r.id=b.release_id WHERE r.platform='compose' AND r.version='0.57.0' AND b.selection_mode='pinned'",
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
        registerCore(omitTextColor = true)
        val key = UUID.randomUUID().toString()
        val body = """{"name":"retry","projectName":"retry"}"""
        val failed = api("POST", "/api/design-systems", body, key)
        assertEquals(HttpStatusCode.UnprocessableEntity, failed.status, failed.bodyAsText())
        assertEquals("COMPOSE_SEED_INVALID", json(failed.bodyAsText()).getValue("error").jsonPrimitive.content)
        for (table in listOf("design_systems", "design_system_versions", "tokens", "appearances")) {
            assertEquals("0", query(db, "SELECT count(*) FROM $table"))
        }
        assertEquals("0", query(db, "SELECT count(*) FROM idempotent_requests WHERE idempotency_key='$key'"))
        val repeated = api("POST", "/api/design-systems", body, key)
        assertEquals(HttpStatusCode.UnprocessableEntity, repeated.status, repeated.bodyAsText())
        assertEquals("0", query(db, "SELECT count(*) FROM design_systems"))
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
        omitTextColor: Boolean = false,
    ) {
        val source = requireNotNull(javaClass.getResourceAsStream("/compose-seed/core-import.json"))
            .bufferedReader().use { json(it.readText()) }
        val body = JsonObject(
            source + mapOf(
                "coreRelease" to JsonObject(
                    source.getValue("coreRelease").jsonObject.let {
                        if (version == null) it else it + ("version" to JsonPrimitive(version))
                    },
                ),
                "components" to kotlinx.serialization.json.JsonArray(
                    source.getValue("components").jsonArray.map {
                        val component = it.jsonObject
                        if (omitTextColor && component.getValue("name").jsonPrimitive.content == "AiUserMessage") {
                            JsonObject(
                                component + (
                                    "properties" to kotlinx.serialization.json.JsonArray(
                                        component.getValue("properties").jsonArray.filter { property ->
                                            property.jsonObject.getValue("name").jsonPrimitive.content != "textColor"
                                        },
                                    )
                                    ),
                            )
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
    ) =
        client.request(path) {
            this.method = HttpMethod.parse(method)
            header("X-Actor-Type", "user")
            header("X-User-Id", "admin")
            header("X-System-Admin", administrator.toString())
            header("X-Project-Id", "project")
            header("X-Project-Role", "owner")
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
        authorizationPolicyPath = null, runFlyway = true, adoptExistingSchema = false, expectedSchemaFingerprint = null,
    )

    private fun withService(
        block: suspend io.ktor.server.testing.ApplicationTestBuilder.(IsolatedPostgresDatabase) -> Unit,
    ) {
        IsolatedPostgresDatabase.create().use { db ->
            integrationTestApplication {
                application { module(configuration(db)) }
                block(db)
            }
        }
    }
}
