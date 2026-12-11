package com.dsbuilder.app

import com.dsbuilder.authorization.AuthorizationPolicyLoader
import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.projects.app.projectsDependencyModules
import com.dsbuilder.projects.core.DatabaseProvider
import io.ktor.server.config.MapApplicationConfig
import org.junit.experimental.categories.Category
import org.koin.dsl.koinApplication
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Category(com.dsbuilder.testing.IntegrationTest::class)
class DatabaseMigrationIntegrationTest {
    @Test
    fun `concurrent projects startup uses non superuser migration owner and restricted runtime`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE ROLE app_admin LOGIN PASSWORD 'admin-test-password'")
                    statement.execute("CREATE ROLE app_runtime LOGIN PASSWORD 'runtime-test-password'")
                    statement.execute("ALTER DATABASE ${postgres.databaseName} OWNER TO app_admin")
                }
            }
            DriverManager.getConnection(postgres.jdbcUrl, "app_admin", "admin-test-password").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("ALTER DEFAULT PRIVILEGES GRANT ALL ON TABLES TO app_runtime")
                    statement.execute("ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON SEQUENCES TO app_runtime")
                    statement.execute("CREATE SEQUENCE application_sequence")
                    statement.execute("CREATE TABLE application_table (id INT)")
                    statement.execute("GRANT CREATE ON SCHEMA public TO app_runtime, PUBLIC")
                    statement.execute("GRANT REFERENCES (id) ON application_table TO app_runtime, PUBLIC")
                }
            }
            val configuration = MapApplicationConfig(
                "database.url" to postgres.jdbcUrl,
                "database.username" to "app_runtime",
                "database.password" to "runtime-test-password",
                "database.migrationUsername" to "app_admin",
                "database.migrationPassword" to "admin-test-password",
                "projects.identity.keycloak.baseUrl" to "http://localhost",
                "projects.identity.keycloak.realm" to "test",
                "projects.identity.keycloak.clientId" to "test",
                "projects.identity.keycloak.clientSecret" to "test",
            )
            val evaluator = PolicyEvaluator(AuthorizationPolicyLoader.load(null))
            com.dsbuilder.consent.di.ConsentRuntime(configuration).use { }
            DriverManager.getConnection(postgres.jdbcUrl, "app_admin", "admin-test-password").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("GRANT UPDATE (revision) ON consent.consent_history TO app_runtime")
                    statement.execute("GRANT CREATE ON SCHEMA consent TO app_runtime")
                }
            }
            val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
            val barrier = java.util.concurrent.CyclicBarrier(2)
            try {
                val starts = List(2) {
                    executor.submit {
                        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS)
                        val app = koinApplication { modules(projectsDependencyModules(configuration, evaluator)) }
                        try {
                            app.koin.get<DatabaseProvider>().use { provider ->
                                org.jetbrains.exposed.v1.jdbc.transactions.transaction(db = provider.database) {
                                    exec("SELECT * FROM projects")
                                }
                            }
                        } finally {
                            app.close()
                        }
                        com.dsbuilder.settings.di.UserSettingsModule(configuration, evaluator).use { it.initialize() }
                        com.dsbuilder.consent.di.ConsentRuntime(configuration).use { }
                    }
                }
                starts.forEach { it.get(90, java.util.concurrent.TimeUnit.SECONDS) }
            } finally {
                executor.shutdownNow()
            }
            DriverManager.getConnection(postgres.jdbcUrl, "app_admin", "admin-test-password").use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("CREATE SEQUENCE future_sequence")
                }
            }
            DriverManager.getConnection(postgres.jdbcUrl, "app_runtime", "runtime-test-password").use { connection ->
                connection.createStatement().use { statement ->
                    assertEquals(
                        1,
                        statement.executeUpdate(
                            "INSERT INTO projects VALUES ('p1', 'Project', NULL, 'ACTIVE', 'owner', now(), now())",
                        ),
                    )
                    statement.execute("SELECT nextval('application_sequence')")
                    statement.execute("INSERT INTO application_table VALUES (1)")
                    statement.executeQuery("SELECT has_column_privilege('application_table', 'id', 'REFERENCES')")
                        .use { rows ->
                            rows.next()
                            assertEquals(false, rows.getBoolean(1))
                        }
                    statement.executeQuery("SELECT has_schema_privilege('consent', 'CREATE')")
                        .use { rows ->
                            rows.next()
                            assertEquals(false, rows.getBoolean(1))
                        }
                    assertFailsWith<SQLException> { statement.execute("TRUNCATE application_table") }
                    assertFailsWith<SQLException> { statement.execute("SELECT setval('application_sequence', 1)") }
                    assertFailsWith<SQLException> { statement.execute("SELECT nextval('future_sequence')") }
                    statement.execute("SELECT * FROM personal_access_tokens")
                    statement.execute("SELECT * FROM consent.consent_history")
                    assertFailsWith<SQLException> {
                        statement.execute(
                            "ALTER TABLE projects ADD COLUMN forbidden TEXT",
                        )
                    }
                    assertFailsWith<SQLException> { statement.execute("CREATE TABLE forbidden (id INT)") }
                    assertFailsWith<SQLException> { statement.execute("SELECT * FROM projects_schema_history") }
                    assertFailsWith<SQLException> { statement.execute("SELECT * FROM user_settings_schema_history") }
                    assertFailsWith<SQLException> {
                        statement.execute(
                            "UPDATE consent.consent_history SET revision = 1",
                        )
                    }
                    assertFailsWith<SQLException> { statement.execute("DELETE FROM consent.consent_history") }
                    assertFailsWith<SQLException> { statement.execute("SELECT * FROM consent.flyway_schema_history") }
                }
            }
        }
    }

    @Test
    fun `existing projects database survives first Flyway migration and restart`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            fun <T> sql(block: (java.sql.Statement) -> T): T = DriverManager.getConnection(
                postgres.jdbcUrl,
                postgres.username,
                postgres.password,
            ).use { connection -> connection.createStatement().use(block) }
            // Schema and data from the pre-Flyway Exposed model, without migration history.
            sql { statement ->
                statement.execute(
                    """
                    CREATE TABLE projects (id VARCHAR(64) PRIMARY KEY, name VARCHAR(255) NOT NULL,
                      description TEXT, status VARCHAR(32) NOT NULL, owner_user_id VARCHAR(128) NOT NULL,
                      created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL);
                    CREATE TABLE project_members (project_id VARCHAR(64) NOT NULL REFERENCES projects(id) ON DELETE CASCADE,
                      user_id VARCHAR(128) NOT NULL, role VARCHAR(32) NOT NULL,
                      created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL, PRIMARY KEY(project_id,user_id));
                    INSERT INTO projects VALUES ('legacy', 'Existing project', 'Existing description', 'ACTIVE',
                      'owner', '2024-01-01 00:00:00', '2024-01-02 00:00:00');
                    INSERT INTO project_members VALUES ('legacy','member','EDITOR',
                      '2024-01-01 00:00:00','2024-01-02 00:00:00');
                    """.trimIndent(),
                )
            }
            fun snapshot(): List<String> = sql { statement ->
                statement.executeQuery(
                    """
                    SELECT row_to_json(p)::text FROM projects p
                    UNION ALL SELECT row_to_json(m)::text FROM project_members m ORDER BY 1
                    """.trimIndent(),
                ).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
            }
            val before = snapshot()
            val configuration = MapApplicationConfig(
                "database.url" to postgres.jdbcUrl,
                "database.username" to postgres.username,
                "database.password" to postgres.password,
            )
            val evaluator = PolicyEvaluator(AuthorizationPolicyLoader.load(null))
            repeat(2) {
                val app = koinApplication { modules(projectsDependencyModules(configuration, evaluator)) }
                try {
                    app.koin.get<DatabaseProvider>().use { provider ->
                        org.jetbrains.exposed.v1.jdbc.transactions.transaction(db = provider.database) {
                            exec("SELECT count(*) FROM projects") { rows ->
                                rows.next()
                                assertEquals(1, rows.getInt(1))
                            }
                        }
                    }
                } finally {
                    app.close()
                }
                assertEquals(before, snapshot())
                sql { statement ->
                    statement.executeQuery(
                        "SELECT version FROM projects_schema_history WHERE success ORDER BY installed_rank",
                    ).use { rows ->
                        assertEquals(listOf("0", "1"), buildList { while (rows.next()) add(rows.getString(1)) })
                    }
                }
            }
        }
    }
}
