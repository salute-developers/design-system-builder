package com.dsbuilder.documentation.app

import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class DatabaseRoleIntegrationTest {
    @Test
    fun `non superuser owner migrates nonempty schema including pg_trgm`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE ROLE doc_admin LOGIN PASSWORD 'admin-test-password'")
                    statement.execute("CREATE ROLE doc_runtime LOGIN PASSWORD 'runtime-test-password'")
                    statement.execute("ALTER DATABASE ${postgres.databaseName} OWNER TO doc_admin")
                    statement.execute(
                        "CREATE FUNCTION public.infra_probe() RETURNS integer LANGUAGE sql AS 'SELECT 42'",
                    )
                }
            }
            val environment = EnvironmentConfiguration(
                mapOf(
                    "DOCUMENTATION_DATABASE_URL" to postgres.jdbcUrl,
                    "DOCUMENTATION_POSTGRES_USER" to "doc_runtime",
                    "DOCUMENTATION_POSTGRES_PASSWORD" to "runtime-test-password",
                    "DOCUMENTATION_MIGRATION_USER" to "doc_admin",
                    "DOCUMENTATION_MIGRATION_PASSWORD" to "admin-test-password",
                ),
            )
            repeat(2) {
                val (database, pool) = createDatabase(environment)
                pool.use {
                    try {
                        pool.connection.use { connection ->
                            connection.createStatement().use { statement ->
                                statement.execute("SELECT * FROM documentation_bundles")
                                statement.execute("SELECT similarity('test', 'test')")
                                assertFailsWith<SQLException> {
                                    statement.execute(
                                        "SELECT * FROM flyway_schema_history",
                                    )
                                }
                            }
                        }
                    } finally {
                        TransactionManager.closeAndUnregister(database)
                    }
                }
                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery(
                            "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                        ).use { rows ->
                            val versions = buildList { while (rows.next()) add(rows.getString(1)) }
                            assertEquals(listOf("0", "1", "2", "3"), versions)
                        }
                        statement.executeQuery("SELECT public.infra_probe()").use { rows ->
                            assertTrue(rows.next())
                            assertEquals(42, rows.getInt(1))
                        }
                    }
                }
            }
        }
    }
}
