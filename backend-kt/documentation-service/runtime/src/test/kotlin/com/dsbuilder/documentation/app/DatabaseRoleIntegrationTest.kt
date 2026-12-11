package com.dsbuilder.documentation.app

import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertFailsWith

@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class DatabaseRoleIntegrationTest {
    @Test
    fun `non superuser owner migrates documentation including pg_trgm`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE ROLE doc_admin LOGIN PASSWORD 'admin-test-password'")
                    statement.execute("CREATE ROLE doc_runtime LOGIN PASSWORD 'runtime-test-password'")
                    statement.execute("ALTER DATABASE ${postgres.databaseName} OWNER TO doc_admin")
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
            }
        }
    }
}
