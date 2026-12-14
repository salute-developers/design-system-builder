package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DraftChangeCandidate
import com.dsbuilder.ds.core.data.populatedDraftHandlers
import com.dsbuilder.ds.core.data.resolvedDraftRevision
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.core.domain.TokenValueShape
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemVersion
import com.dsbuilder.ds.designsystems.application.PublishDesignSystemResult
import com.dsbuilder.ds.designsystems.data.ExposedDesignSystemVersionRepository
import com.dsbuilder.ds.designsystems.data.ExposedDraftChangeRepository
import com.dsbuilder.ds.designsystems.data.designSystemDraftChangeHandler
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersionId
import com.dsbuilder.ds.designsystems.domain.DraftChangeRevertResult
import com.dsbuilder.ds.themes.data.themeDraftChangeHandlers
import com.dsbuilder.ds.themes.data.themeDraftChangePolicy
import com.dsbuilder.ds.tokens.data.tokenDraftChangeHandlers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.postgresql.PGConnection
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** V26: согласованное преобразование истории, журнала и основы новых тем без побочных записей. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class CanonicalTokenValueMigrationPostgresIntegrationTest {
    @Test
    fun `migration matches domain shapes preserves metadata and supports revert and publication`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.startMeasured()
            flyway(postgres, "25").measuredMigrate()
            connection(postgres).use { sql ->
                val fixture = TokenValueShapeMigrationFixture(sql)
                val before = VALUE_TABLES.associateWith { fixture.rows(it) }
                val metadata = METADATA_TABLES.associateWith { fixture.rows(it) }
                val triggers = fixture.rows("pg_trigger")
                val database = database(postgres)
                val journal = journal()
                val previous = historicalChanges(database, fixture)
                sql.createStatement().use { it.execute("LISTEN ds_draft_invalidations") }

                assertEquals(1, flyway(postgres, "26").measuredMigrate().migrationsExecuted)

                VALUE_TABLES.forEach { table ->
                    val expected = before.getValue(table).map { row ->
                        val value = requireNotNull(TokenValueShape.canonical(row.jsonObject["value"]))
                        JsonObject(row.jsonObject + ("value" to value))
                    }.sortedBy(JsonElement::toString)
                    assertEquals(expected, fixture.rows(table), table)
                }
                METADATA_TABLES.forEach { assertEquals(metadata[it], fixture.rows(it), it) }
                assertEquals(triggers, fixture.rows("pg_trigger"))
                assertTrue(sql.unwrap(PGConnection::class.java).getNotifications(100).isNullOrEmpty())
                flyway(postgres, BEFORE_DATA_MIGRATIONS).measuredMigrate()
                JournalSchemaFixture.applyTo(sql)
                assertMigratedReads(postgres, fixture)
                val after = changes(database, journal, fixture)
                assertEquals(
                    previous.filter { it.change.entityId != fixture.shapeOnly }
                        .map { it.entityType to it.change.entityId }.toSet(),
                    after.map { it.entityType to it.entityId }.toSet(),
                )
                assertTrue(after.none { it.entityId == fixture.shapeOnly || it.entityId == fixture.initial })
                val real = after.single { it.entityId == fixture.changed }
                assertEquals(
                    previous.single { it.change.entityId == fixture.changed }.change.changedPaths,
                    real.changedPaths,
                )
                revert(database, journal, fixture, fixture.changed, setOf("/value/fontSize"))
                assertEquals(
                    json("""[{"fontSize":14,"lineHeight":24}]"""),
                    changes(database, journal, fixture).single { it.entityId == fixture.changed }
                        .currentValue?.get("value"),
                )
                revert(database, journal, fixture, fixture.changed)
                revert(database, journal, fixture, fixture.created)
                revert(database, journal, fixture, fixture.deleted)
                assertTrue(changes(database, journal, fixture).none { it.entityType == "token-value" })
                transaction(database) {
                    val result = runBlocking {
                        ExposedDesignSystemVersionRepository(
                            journal,
                            com.dsbuilder.ds.components.data.ExposedCompatibilityChecker(),
                        ).publish(
                            ProjectId("project"),
                            CreateDesignSystemVersion(
                                DesignSystemId(fixture.owner),
                                DesignSystemVersionId(fixture.draft),
                                resolvedDraftRevision(fixture.draft),
                                "2.0.0",
                                "Canonical shapes",
                            ),
                        )
                    }
                    assertIs<PublishDesignSystemResult.Published>(result)
                }
                assertTrue(changes(database, journal, fixture).isEmpty())
                assertProtected(sql)
            }
        }
    }

    @Test
    fun `failed migration rolls back values metadata trigger state and notifications atomically`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.startMeasured()
            flyway(postgres, "25").measuredMigrate()
            connection(postgres).use { sql ->
                val fixture = TokenValueShapeMigrationFixture(sql)
                fixture.execute(
                    "CREATE FUNCTION reject_shape_migration() RETURNS trigger LANGUAGE plpgsql " +
                        "AS $$ BEGIN RAISE EXCEPTION 'injected'; END $$",
                )
                fixture.execute(
                    "CREATE TRIGGER reject_shape_migration BEFORE UPDATE ON token_value_creation_baselines " +
                        "FOR EACH ROW EXECUTE FUNCTION reject_shape_migration()",
                )
                val before = (VALUE_TABLES + METADATA_TABLES + "pg_trigger").associateWith { fixture.rows(it) }
                fixture.execute("LISTEN ds_draft_invalidations")
                assertFailsWith<FlywayException> { flyway(postgres, "26").measuredMigrate() }
                before.forEach { (table, rows) -> assertEquals(rows, fixture.rows(table), table) }
                assertTrue(sql.unwrap(PGConnection::class.java).getNotifications(100).isNullOrEmpty())
                assertProtected(sql)
                fixture.execute("DROP TRIGGER reject_shape_migration ON token_value_creation_baselines")
                fixture.execute("DROP FUNCTION reject_shape_migration()")
                assertEquals(1, flyway(postgres, "26").measuredMigrate().migrationsExecuted)
            }
        }
    }

    @Test
    fun `repeated transformation is harmless and restores every original trigger mode`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.startMeasured()
            flyway(postgres, "25").measuredMigrate()
            connection(postgres).use { sql ->
                val fixture = TokenValueShapeMigrationFixture(sql)
                flyway(postgres, "26").measuredMigrate()
                val before = (VALUE_TABLES + METADATA_TABLES).associateWith { fixture.rows(it) }
                listOf("O" to "ENABLE", "D" to "DISABLE", "R" to "ENABLE REPLICA", "A" to "ENABLE ALWAYS")
                    .forEach { (state, command) ->
                        fixture.execute(
                            "ALTER TABLE token_value_revisions $command TRIGGER token_value_revisions_touch_draft",
                        )
                        sql.autoCommit = false
                        try {
                            fixture.execute(migrationSql())
                            sql.commit()
                        } finally {
                            sql.rollback()
                            sql.autoCommit = true
                        }
                        assertEquals(
                            state,
                            fixture.scalar(
                                "SELECT tgenabled FROM pg_trigger WHERE tgrelid='token_value_revisions'::regclass " +
                                    "AND tgname='token_value_revisions_touch_draft'",
                            ),
                        )
                        before.forEach { (table, rows) -> assertEquals(rows, fixture.rows(table), table) }
                    }
            }
        }
    }

    private fun assertMigratedReads(
        postgres: PostgreSQLContainer<Nothing>,
        fixture: TokenValueShapeMigrationFixture,
    ) {
        integrationTestApplication {
            application {
                module(
                    DsServiceConfiguration(
                        0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000, null, false, false, null,
                    ),
                )
            }
            val api = JournalHttpFixture(client, "project")
            val root = "/api/design-systems/${fixture.owner}"
            val addressed = api.get("$root/token-values/${fixture.changed}").jsonObject
            val token = addressed.getValue("tokenId").jsonPrimitive.content
            val tenant = api.get("$root/tenants/${fixture.tenant}/token-values?tokenIds=$token").jsonArray
                .single().jsonObject
            val tokenValues = api.get("$root/tokens/$token/values?tenantId=${fixture.tenant}").jsonArray
                .single().jsonObject
            val expected = json("""[{"fontSize":16,"lineHeight":24}]""")
            listOf(addressed, tenant, tokenValues).forEach { assertEquals(expected, it["value"]) }
        }
    }

    /** На V25 ещё нет метаданных пакетного журнала: сравниваем предметные отличия и ту же политику видимости. */
    private fun historicalChanges(db: Database, fixture: TokenValueShapeMigrationFixture) = transaction(db) {
        val handlers = listOf(designSystemDraftChangeHandler()) +
            themeDraftChangeHandlers() + tokenDraftChangeHandlers()
        val candidates = populatedDraftHandlers(handlers, fixture.owner, 2, 1).flatMap { handler ->
            handler.describe(fixture.owner, 2, 1).map { DraftChangeCandidate(handler.entityType, it) }
        }
        themeDraftChangePolicy().visible(fixture.draft, candidates)
    }

    private fun changes(db: Database, journal: ExposedDraftChangeRepository, fixture: TokenValueShapeMigrationFixture) =
        transaction(db) {
            runBlocking { journal.list(ProjectId("project"), false, DesignSystemId(fixture.owner), null) }
        }.orEmpty()

    private fun revert(
        db: Database,
        journal: ExposedDraftChangeRepository,
        fixture: TokenValueShapeMigrationFixture,
        id: UUID,
        paths: Set<String> = emptySet(),
    ) {
        val change = changes(db, journal, fixture).single { it.entityId == id }
        transaction(db) {
            assertEquals(
                DraftChangeRevertResult.Reverted,
                runBlocking {
                    journal.revert(
                        ProjectId("project"),
                        false,
                        DesignSystemId(fixture.owner),
                        change.changeId,
                        change.editRevision,
                        paths,
                    )
                },
            )
        }
    }

    private fun assertProtected(sql: Connection) {
        val error = assertFailsWith<SQLException> {
            sql.createStatement().use { it.execute("UPDATE token_value_revisions SET value=NULL") }
        }
        assertEquals("40001", error.sqlState)
    }

    private fun journal() = ExposedDraftChangeRepository(
        listOf(designSystemDraftChangeHandler()) + themeDraftChangeHandlers() + tokenDraftChangeHandlers(),
        listOf(themeDraftChangePolicy()),
    )

    private fun database(postgres: PostgreSQLContainer<Nothing>) = Database.connect(
        postgres.jdbcUrl,
        user = postgres.username,
        password = postgres.password,
    )

    private fun flyway(postgres: PostgreSQLContainer<Nothing>, target: String) = Flyway.configure()
        .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        .locations("classpath:dsbuilder/ds/db/migration").target(target).load()

    private fun connection(postgres: PostgreSQLContainer<Nothing>): Connection =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)

    private fun migrationSql() = requireNotNull(
        javaClass.getResourceAsStream(
            "/dsbuilder/ds/db/migration/V26__canonical_token_value_shapes.sql",
        ),
    ).bufferedReader().use { it.readText() }

    private fun json(value: String) = Json.parseToJsonElement(value)

    private companion object {
        val VALUE_TABLES = listOf("token_value_revisions", "token_value_creation_baselines")
        val METADATA_TABLES = listOf(
            "entity_edit_states",
            "entity_edit_paths",
            "design_system_versions",
            "draft_transaction_markers",
        )
    }
}
