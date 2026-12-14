package com.dsbuilder.ds.app

import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

/** Сценарии не разделяют данные и изменения схемы, удаление одной БД не затрагивает другую. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class IsolatedPostgresDatabaseTest {
    @Test
    fun `each scenario has a distinct database and cleanup leaves its neighbour intact`() {
        IsolatedPostgresDatabase.create().use { first ->
            IsolatedPostgresDatabase.create().use { second ->
                assertNotEquals(first.jdbcUrl, second.jdbcUrl)
                connection(first).use { connection ->
                    connection.createStatement().use {
                        it.execute("CREATE TABLE isolation_probe(value integer)")
                        it.execute("INSERT INTO isolation_probe VALUES (42)")
                    }
                }
                first.analyze()
                connection(first).use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("SELECT value FROM isolation_probe").use { rows ->
                            rows.next()
                            assertEquals(42, rows.getInt(1))
                        }
                    }
                }
                connection(second).use { connection ->
                    connection.createStatement().use { statement ->
                        statement.executeQuery("SELECT to_regclass('isolation_probe') IS NULL").use {
                            it.next()
                            assertEquals(true, it.getBoolean(1))
                        }
                        statement.executeQuery("SELECT count(*) FROM tokens").use {
                            it.next()
                            assertEquals(0, it.getInt(1))
                        }
                        statement.executeQuery("SELECT bool_and(success) FROM flyway_schema_history").use {
                            it.next()
                            assertEquals(true, it.getBoolean(1))
                        }
                    }
                }
                first.close()
                assertFailsWith<SQLException> { connection(first).close() }
                connection(second).use { assertEquals(true, it.isValid(1)) }
            }
        }
    }

    @Test
    fun `exception with leaked connection removes database and does not change template`() {
        val first = IsolatedPostgresDatabase.create(16)
        val leaked = connection(first)
        try {
            assertFailsWith<IllegalStateException> {
                first.use {
                    leaked.createStatement().use { statement ->
                        statement.execute("CREATE TABLE failure_probe(value integer)")
                    }
                    error("injected failure")
                }
            }
            assertFailsWith<SQLException> { connection(first).close() }
            first.close()
            IsolatedPostgresDatabase.create(16).use { next ->
                connection(next).use { conn ->
                    conn.prepareStatement("SELECT count(*) FROM pg_database WHERE datname = ?").use { statement ->
                        statement.setString(1, first.jdbcUrl.substringBefore('?').substringAfterLast('/'))
                        statement.executeQuery().use {
                            it.next()
                            assertEquals(0, it.getInt(1))
                        }
                    }
                    conn.createStatement().use { statement ->
                        statement.executeQuery("SELECT to_regclass('failure_probe') IS NULL").use {
                            it.next()
                            assertEquals(true, it.getBoolean(1))
                        }
                    }
                }
            }
        } finally {
            leaked.close()
            first.close()
        }
    }

    @Test
    fun `empty database preserves genuine migration starting point`() {
        IsolatedPostgresDatabase.empty(16).use { database ->
            connection(database).use { conn ->
                conn.createStatement().use { statement ->
                    statement.executeQuery("SELECT to_regclass('flyway_schema_history') IS NULL").use {
                        it.next()
                        assertEquals(true, it.getBoolean(1))
                    }
                }
            }
        }
    }

    private fun connection(database: IsolatedPostgresDatabase) =
        DriverManager.getConnection(database.jdbcUrl, database.username, database.password)
}
