package com.dsbuilder.app

import com.dsbuilder.authorization.AuthorizationPolicyLoader
import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.projects.app.projectsDependencyModules
import com.dsbuilder.projects.core.DatabaseProvider
import com.dsbuilder.runtime.DatabaseMigration
import io.ktor.server.config.MapApplicationConfig
import org.koin.dsl.koinApplication
import org.junit.experimental.categories.Category
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Category(com.dsbuilder.testing.IntegrationTest::class)
class DatabaseMigrationIntegrationTest {
    @Test
    fun `migration role owns schema and runtime can write but cannot change schema`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            fun admin(sql: String) = DriverManager.getConnection(
                postgres.jdbcUrl, postgres.username, postgres.password,
            ).use { connection -> connection.createStatement().use { it.execute(sql) } }
            admin("CREATE ROLE app_runtime LOGIN PASSWORD 'runtime-test-password'")
            val migration = DatabaseMigration(
                postgres.jdbcUrl, "app_runtime", "runtime-test-password", postgres.username, postgres.password,
            )
            val projectsSql = requireNotNull(javaClass.getResource("/dsbuilder/projects/db/migration/V1__projects_schema.sql")).readText()
            repeat(2) {
                migration.run("public") {
                    admin(projectsSql)
                    admin("CREATE TABLE IF NOT EXISTS example (id BIGSERIAL PRIMARY KEY, name TEXT)")
                    admin("CREATE TABLE IF NOT EXISTS projects_schema_history (id INTEGER)")
                }
            }
            DriverManager.getConnection(postgres.jdbcUrl, "app_runtime", "runtime-test-password").use { connection ->
                connection.createStatement().use { statement ->
                    assertEquals(1, statement.executeUpdate("INSERT INTO example(name) VALUES ('test')"))
                    assertEquals(1, statement.executeUpdate(
                        "INSERT INTO projects VALUES ('p1', 'Project', NULL, 'ACTIVE', 'owner', now(), now())",
                    ))
                    assertFailsWith<SQLException> { statement.execute("ALTER TABLE example ADD COLUMN forbidden TEXT") }
                    assertFailsWith<SQLException> { statement.execute("SELECT * FROM projects_schema_history") }
                }
            }
        }
    }

    @Test
    fun `existing projects database survives first Flyway migration and restart`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            fun <T> sql(block: (java.sql.Statement) -> T): T = DriverManager.getConnection(
                postgres.jdbcUrl, postgres.username, postgres.password,
            ).use { connection -> connection.createStatement().use(block) }
            // Schema and data from the pre-Flyway Exposed model, without migration history.
            sql { statement ->
                statement.execute("""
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
                """.trimIndent())
            }
            fun snapshot(): List<String> = sql { statement ->
                statement.executeQuery("""
                    SELECT row_to_json(p)::text FROM projects p
                    UNION ALL SELECT row_to_json(m)::text FROM project_members m ORDER BY 1
                """.trimIndent()).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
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
                            exec("SELECT count(*) FROM projects") { rows -> rows.next(); assertEquals(1, rows.getInt(1)) }
                        }
                    }
                } finally {
                    app.close()
                }
                assertEquals(before, snapshot())
                sql { statement ->
                    statement.executeQuery("SELECT version FROM projects_schema_history WHERE success ORDER BY installed_rank").use { rows ->
                        assertEquals(listOf("0", "1"), buildList { while (rows.next()) add(rows.getString(1)) })
                    }
                }
            }
        }
    }

}
