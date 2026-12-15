package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.ExposedTransactionRunner
import com.dsbuilder.ds.core.data.PostgresTransactionFailureMapper
import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class FlywayPostgresIntegrationTest {
    @Test
    fun `baseline migrates empty database adopts matching legacy schema and rejects drift`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.startMeasured()
            val cleanUrl = postgres.jdbcUrl
            val flyway = flyway(cleanUrl, postgres.username, postgres.password)

            assertEquals(MIGRATION_COUNT, flyway.measuredMigrate().migrationsExecuted)
            assertEquals(0, flyway.measuredMigrate().migrationsExecuted)
            assertTrue(flyway.validateWithResult().validationSuccessful)
            val migrated = connection(cleanUrl, postgres).use(SchemaFingerprintCalculator()::calculate)
            connection(cleanUrl, postgres).use(::assertComponentImportGuards)
            assertFailureRollsBack(cleanUrl, postgres)

            val upgradeUrl = createDatabase(postgres, "upgrade_from_dev")
            val flywayDev = Flyway.configure()
                .dataSource(upgradeUrl, postgres.username, postgres.password)
                .locations("classpath:dsbuilder/ds/db/migration")
                .target("6")
                .load()
            assertEquals(6, flywayDev.measuredMigrate().migrationsExecuted)
            assertTrue(flywayDev.validateWithResult().validationSuccessful)
            val upgradedFlyway = flyway(upgradeUrl, postgres.username, postgres.password)
            assertEquals(MIGRATION_COUNT - 6, upgradedFlyway.measuredMigrate().migrationsExecuted)
            assertTrue(upgradedFlyway.validateWithResult().validationSuccessful)
            assertEquals(migrated, connection(upgradeUrl, postgres).use(SchemaFingerprintCalculator()::calculate))

            val matchingUrl = createDatabase(postgres, "matching_legacy")
            connection(matchingUrl, postgres).use(::applyBaselineWithoutHistory)
            val expected = connection(matchingUrl, postgres).use(SchemaFingerprintCalculator()::calculate)
            assertEquals(BASELINE_SCHEMA_FINGERPRINT, expected)
            assertNotEquals(expected, migrated)
            // Существующая тема legacy-базы: V5 даёт ей копию общей палитры и системные группы.
            connection(matchingUrl, postgres).use(::seedLegacyTheme)
            connection(matchingUrl, postgres).use { connection ->
                ExistingDatabaseAdopter(SchemaFingerprintCalculator()).adopt(
                    connection,
                    flyway(matchingUrl, postgres.username, postgres.password),
                    BASELINE_SCHEMA_FINGERPRINT,
                )
            }
            connection(matchingUrl, postgres).use { assertTrue(hasHistory(it)) }
            val adopted = flyway(matchingUrl, postgres.username, postgres.password).measuredMigrate()
            assertEquals(MIGRATION_COUNT - 1, adopted.migrationsExecuted)
            assertEquals(migrated, connection(matchingUrl, postgres).use(SchemaFingerprintCalculator()::calculate))
            connection(matchingUrl, postgres).use(::assertThemePaletteBackfill)

            val driftedUrl = createDatabase(postgres, "drifted_legacy")
            connection(driftedUrl, postgres).use { connection ->
                applyBaselineWithoutHistory(connection)
                connection.createStatement().use {
                    it.execute(
                        "ALTER TABLE design_systems ADD COLUMN unexpected_drift text",
                    )
                }
                assertFailsWith<IllegalStateException> {
                    ExistingDatabaseAdopter(SchemaFingerprintCalculator()).adopt(
                        connection,
                        flyway(driftedUrl, postgres.username, postgres.password),
                        BASELINE_SCHEMA_FINGERPRINT,
                    )
                }
                assertFalse(hasHistory(connection))
            }
        }
    }

    @Test
    fun `runtime migrates nonempty schema with non superuser owner and limited role`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            connection(postgres.jdbcUrl, postgres).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE ROLE ds_admin LOGIN PASSWORD 'admin-test-password'")
                    statement.execute("CREATE ROLE ds_runtime LOGIN PASSWORD 'runtime-test-password'")
                    statement.execute("ALTER DATABASE ${postgres.databaseName} OWNER TO ds_admin")
                }
            }
            val config = DsServiceConfiguration.fromEnvironment(
                mapOf(
                    "DS_DATABASE_URL" to postgres.jdbcUrl,
                    "DS_DATABASE_USER" to "ds_runtime",
                    "DS_DATABASE_PASSWORD" to "runtime-test-password",
                    "DS_MIGRATION_USER" to "ds_admin",
                    "DS_MIGRATION_PASSWORD" to "admin-test-password",
                ),
            )
            DriverManager.getConnection(postgres.jdbcUrl, "ds_admin", "admin-test-password").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("ALTER DEFAULT PRIVILEGES GRANT ALL ON TABLES TO ds_runtime")
                    statement.execute("ALTER DEFAULT PRIVILEGES GRANT ALL ON SEQUENCES TO ds_runtime")
                    statement.execute(
                        "CREATE FUNCTION public.infra_probe() RETURNS integer LANGUAGE sql AS 'SELECT 42'",
                    )
                }
            }
            repeat(2) {
                createDsRuntime(config).use { runtime -> assertTrue(runtime.flywayValidated) }
                connection(postgres.jdbcUrl, postgres).use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery(
                            "SELECT version, type, success FROM flyway_schema_history ORDER BY installed_rank",
                        ).use { rows ->
                            assertTrue(rows.next())
                            assertEquals("0", rows.getString(1))
                            assertEquals("BASELINE", rows.getString(2))
                            assertTrue(rows.getBoolean(3))
                            val versions = buildList {
                                while (rows.next()) {
                                    assertTrue(rows.getBoolean(3))
                                    add(rows.getString(1))
                                }
                            }
                            assertEquals(MIGRATION_COUNT, versions.size)
                            assertEquals("1", versions.first())
                        }
                        statement.executeQuery("SELECT public.infra_probe()").use { rows ->
                            assertTrue(rows.next())
                            assertEquals(42, rows.getInt(1))
                        }
                    }
                }
            }
            DriverManager.getConnection(
                postgres.jdbcUrl,
                config.databaseUser,
                config.databasePassword,
            ).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("SELECT * FROM design_systems")
                    assertFailsWith<SQLException> { statement.execute("SELECT * FROM flyway_schema_history") }
                    assertFailsWith<SQLException> { statement.execute("SELECT * FROM v15_color_token_backup") }
                    assertFailsWith<SQLException> { statement.execute("SELECT * FROM v25_typography_backup") }
                    assertFailsWith<SQLException> {
                        statement.execute(
                            "SELECT nextval('v15_color_token_backup_id_seq')",
                        )
                    }
                    assertFailsWith<SQLException> {
                        statement.execute(
                            "SELECT nextval('v25_typography_backup_id_seq')",
                        )
                    }
                    assertFailsWith<SQLException> {
                        statement.execute(
                            "ALTER TABLE design_systems ADD COLUMN forbidden TEXT",
                        )
                    }
                }
            }
        }
    }

    private fun assertFailureRollsBack(url: String, postgres: PostgreSQLContainer<Nothing>) {
        connection(url, postgres).use { connection ->
            connection.createStatement().use {
                it.execute("CREATE TABLE transaction_probe(value integer NOT NULL UNIQUE)")
                it.execute("INSERT INTO transaction_probe(value) VALUES (2)")
            }
        }
        val database = Database.connect(url, user = postgres.username, password = postgres.password)
        val result = runBlocking {
            ExposedTransactionRunner(database, PostgresTransactionFailureMapper()).required<Unit> {
                TransactionManager.current().exec("INSERT INTO transaction_probe(value) VALUES (1)")
                DsResult.Failure(DsFailure.Unprocessable("probe", "probe"))
            }
        }
        assertTrue(result is DsResult.Failure)
        val conflict = runBlocking {
            ExposedTransactionRunner(database, PostgresTransactionFailureMapper()).required<Unit> {
                TransactionManager.current().exec("INSERT INTO transaction_probe(value) VALUES (2)")
                DsResult.Success(Unit)
            }
        }
        assertTrue((conflict as DsResult.Failure).error is DsFailure.Conflict)
        connection(url, postgres).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT count(*) FROM transaction_probe").use { rows ->
                    assertTrue(rows.next())
                    assertEquals(1, rows.getInt(1))
                }
            }
        }
    }

    /** Тема и общая палитра в базе db-service до принятия Flyway. */
    private fun seedLegacyTheme(connection: Connection) {
        connection.createStatement().use { statement ->
            statement.execute(
                "INSERT INTO design_systems (id, name, project_name) " +
                    "VALUES ('11111111-1111-4111-8111-111111111111', 'legacy', 'legacy')",
            )
            statement.execute(
                "INSERT INTO tenants (id, design_system_id, name) VALUES " +
                    "('22222222-2222-4222-8222-222222222222', " +
                    "'11111111-1111-4111-8111-111111111111', 'legacy_default')",
            )
            statement.execute(
                "INSERT INTO palette (type, shade, saturation, value) VALUES " +
                    "('general', 'green', 500, '#1A9E32'), ('general', 'green', 600, '#108E28'), " +
                    "('additional', 'h130', 500, '#12A12F')",
            )
        }
    }

    /** V5 даёт существующей теме копию общей палитры и пять системных групп. */
    private fun assertThemePaletteBackfill(connection: Connection) {
        fun count(sql: String) = connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                rows.next()
                rows.getInt(1)
            }
        }
        val tenant = "'22222222-2222-4222-8222-222222222222'"
        assertEquals(3, count("SELECT count(*) FROM tenant_palette_template WHERE tenant_id = $tenant"))
        assertEquals(
            5,
            count("SELECT count(*) FROM tenant_palette_groups WHERE tenant_id = $tenant AND kind = 'system'"),
        )
        assertEquals(
            1,
            count(
                "SELECT count(*) FROM tenant_palette_groups g JOIN tenant_palette_group_revisions r " +
                    "ON r.group_id = g.id WHERE g.system_key = 'status' AND r.label = 'Статус'",
            ),
        )
    }

    private fun applyBaselineWithoutHistory(connection: Connection) {
        val sql = requireNotNull(
            javaClass.getResource("/dsbuilder/ds/db/migration/V1__db_service_baseline.sql"),
        ).readText()
        sql.split(Regex("--> statement-breakpoint\\s*"))
            .map(String::trim)
            .filter(String::isNotEmpty)
            .forEach { statement -> connection.createStatement().use { it.execute(statement) } }
    }

    private fun assertComponentImportGuards(connection: Connection) {
        assertFailsWith<SQLException> {
            connection.createStatement().use {
                it.execute("DELETE FROM state_sets WHERE id = '00000000-0000-4000-8000-0000000000ff'")
            }
        }
        assertFailsWith<SQLException> {
            connection.createStatement().use { it.execute("TRUNCATE states") }
        }
        assertFailsWith<SQLException> {
            connection.createStatement().use {
                it.execute("INSERT INTO state_sets(state_ids) VALUES (ARRAY[gen_random_uuid()])")
            }
        }
        connection.createStatement().use { statement ->
            statement.executeQuery(
                """
                INSERT INTO state_sets(state_ids)
                VALUES (ARRAY[
                    '00000000-0000-4000-8000-000000000002'::uuid,
                    '00000000-0000-4000-8000-000000000001'::uuid,
                    '00000000-0000-4000-8000-000000000002'::uuid
                ])
                RETURNING state_ids::text
                """.trimIndent(),
            ).use { rows ->
                assertTrue(rows.next())
                assertEquals(
                    "{00000000-0000-4000-8000-000000000001,00000000-0000-4000-8000-000000000002}",
                    rows.getString(1),
                )
            }
        }
    }

    private fun createDatabase(postgres: PostgreSQLContainer<Nothing>, name: String): String {
        connection(postgres.jdbcUrl, postgres).use { connection ->
            connection.createStatement().use { it.execute("CREATE DATABASE $name") }
        }
        return postgres.jdbcUrl.substringBeforeLast('/') + "/$name"
    }

    private fun connection(url: String, postgres: PostgreSQLContainer<Nothing>): Connection =
        DriverManager.getConnection(url, postgres.username, postgres.password)

    private fun flyway(url: String, user: String, password: String, target: String = "latest"): Flyway =
        Flyway.configure()
            .dataSource(url, user, password)
            .locations("classpath:dsbuilder/ds/db/migration")
            .baselineVersion("1")
            .baselineDescription("verified db-service schema")
            .target(target)
            .load()

    private fun hasHistory(connection: Connection): Boolean =
        connection.prepareStatement("SELECT to_regclass('public.flyway_schema_history') IS NOT NULL").use { statement ->
            statement.executeQuery().use { rows -> rows.next() && rows.getBoolean(1) }
        }

    private companion object {
        const val BASELINE_SCHEMA_FINGERPRINT = "7770cff86df2e5b81da0e0461da2f2bec1f3bb7e2c1cfc1afc230b5a3368ea55"
    }
}

internal const val MIGRATION_COUNT = 48

/**
 * Последняя миграция перед разовыми переносами данных V46–V47: тесты старых миграций проверяют свои фикстуры без
 * дописанных токенов подсветки и исправлений сидов (их проверяют `SyntaxTokensMigrationPostgresIntegrationTest` и
 * `ComponentSeedUpgradesMigrationPostgresIntegrationTest`).
 */
internal const val BEFORE_DATA_MIGRATIONS = "45"

/** Число миграций до [BEFORE_DATA_MIGRATIONS] включительно; номера 35, 43 и 44 отсутствуют. */
internal const val BEFORE_DATA_MIGRATION_COUNT = 42
