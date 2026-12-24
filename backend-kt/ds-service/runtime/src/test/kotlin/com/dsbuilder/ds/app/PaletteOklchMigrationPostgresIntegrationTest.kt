package com.dsbuilder.ds.app

import org.flywaydb.core.Flyway
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** V55 добавляет OKLCH-палитру дизайнеров отдельной таблицей и не трогает HEX-палитру. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class PaletteOklchMigrationPostgresIntegrationTest {
    @Test
    fun `migration stores the designers oklch palette next to an unchanged hex palette`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { postgres ->
            postgres.start()
            flyway(postgres, "54").migrate()
            connection(postgres).use { connection ->
                connection.createStatement().use {
                    it.execute(
                        "INSERT INTO palette (type, shade, saturation, value) VALUES " +
                            "('general', 'red', 500, '#FF293E'), ('additional', 'h0', 500, '#E10000')",
                    )
                }
                val hexBefore = paletteSnapshot(connection)

                assertEquals(1, flyway(postgres, "55").migrate().migrationsExecuted)

                assertEquals(hexBefore, paletteSnapshot(connection), "HEX-палитра не меняется")
                assertEquals("306", scalar(connection, "SELECT count(*) FROM palette_oklch"))
                assertEquals("0", scalar(connection, "SELECT count(*) FROM palette_oklch WHERE type <> 'general'"))
                assertEquals(
                    "oklch(62.62% 0.2416 21.07)",
                    scalar(
                        connection,
                        "SELECT value FROM palette_oklch WHERE shade = 'red' AND saturation = 500",
                    ),
                )
                assertEquals("15", scalar(connection, "SELECT count(*) FROM palette_oklch WHERE shade = 'violet'"))
                assertEquals(
                    "2",
                    scalar(
                        connection,
                        "SELECT count(*) FROM palette_oklch WHERE shade = 'gray' AND saturation IN (125, 175)",
                    ),
                )
                assertEquals(
                    "red.1000|gray.50",
                    scalar(
                        connection,
                        "SELECT (SELECT shade || '.' || saturation FROM palette_oklch ORDER BY position LIMIT 1) " +
                            "|| '|' || (SELECT shade || '.' || saturation FROM palette_oklch " +
                            "ORDER BY position DESC LIMIT 1)",
                    ),
                )
                assertFailsWith<SQLException>("значение только в OKLCH") {
                    connection.createStatement().use {
                        it.execute(
                            "INSERT INTO palette_oklch (type, shade, saturation, value, position) " +
                                "VALUES ('general', 'mint', 500, '#00FF00', 999)",
                        )
                    }
                }
            }
        }
    }

    private fun paletteSnapshot(connection: Connection): String = scalar(
        connection,
        "SELECT coalesce(string_agg(id || ':' || type || ':' || shade || ':' || saturation || ':' || value || ':' || " +
            "updated_at, ',' ORDER BY id), '') FROM palette",
    )

    private fun flyway(postgres: PostgreSQLContainer<Nothing>, target: String = "latest") = Flyway.configure()
        .dataSource(postgres.jdbcUrl, postgres.username, postgres.password)
        .locations("classpath:dsbuilder/ds/db/migration").target(target).load()

    private fun connection(postgres: PostgreSQLContainer<Nothing>): Connection =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password)

    private fun scalar(connection: Connection, query: String): String = connection.createStatement().use { statement ->
        statement.executeQuery(query).use { rows ->
            check(rows.next())
            rows.getString(1)
        }
    }
}
