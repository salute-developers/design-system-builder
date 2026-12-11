package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.data.BatchJdbc
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Исправление старых часов и разделение инвалидации состава и времени фактической записи. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionOrderMigrationPostgresIntegrationTest {
    @Test
    fun `commands are ordered by first actual write rather than transaction start`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            val fixture = transaction(db = db) { JournalProjectionSqlFixture(0) }
            fun connection() = java.sql.DriverManager.getConnection(
                postgres.jdbcUrl,
                postgres.username,
                postgres.password,
            )
            fun write(sql: java.sql.Connection, action: UUID): Instant {
                sql.prepareStatement("SELECT set_config('ds.journal_action_id',?,true)").use {
                    it.setString(1, action.toString())
                    it.execute()
                }
                val memberTime = sql.prepareStatement(
                    "INSERT INTO entity_edit_states(design_system_version_id,design_system_id,last_actor_id," +
                        "entity_type,entity_id,revision) VALUES (?,?,?,'order-fixture',?,1) RETURNING updated_at",
                ).use {
                    it.setObject(1, fixture.draft)
                    it.setObject(2, fixture.owner)
                    it.setObject(3, action)
                    it.setObject(4, UUID.randomUUID())
                    it.executeQuery().use { rows ->
                        rows.next()
                        rows.getTimestamp(1).toInstant()
                    }
                }
                val groupTime = sql.prepareStatement(
                    "SELECT changed_at FROM journal_actions " +
                        "WHERE design_system_version_id=? AND action_id=?",
                ).use {
                    it.setObject(1, fixture.draft)
                    it.setObject(2, action)
                    it.executeQuery().use { rows ->
                        rows.next()
                        rows.getTimestamp(1).toInstant()
                    }
                }
                assertEquals(memberTime, groupTime)
                return groupTime
            }
            connection().use { first ->
                first.autoCommit = false
                first.createStatement().use { it.execute("SELECT now()") }
                connection().use { second ->
                    second.autoCommit = false
                    val early = write(second, UUID.randomUUID())
                    second.commit()
                    val late = write(first, UUID.randomUUID())
                    first.commit()
                    assertTrue(late > early)
                    first.createStatement().use { statement ->
                        statement.executeQuery("SELECT nullif(current_setting('ds.journal_written_at',true),'')").use {
                            it.next()
                            assertEquals(null, it.getString(1))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `migration repairs drift and membership transfers do not promote the previous group`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            transaction(db = db) {
                val fixture = JournalProjectionSqlFixture(0)
                val jdbc = BatchJdbc()
                val original = UUID.randomUUID()
                val next = UUID.randomUUID()
                val members = listOf(UUID.randomUUID(), UUID.randomUUID())
                jdbc.query("SELECT set_config('ds.journal_action_id',?,true)", original.toString())
                for (id in members) {
                    jdbc.query(
                        "INSERT INTO entity_edit_states(design_system_version_id,design_system_id,last_actor_id," +
                            "entity_type,entity_id,revision) " +
                            "VALUES (?,?,?,'order-fixture',?,1)",
                        fixture.draft,
                        fixture.owner,
                        original,
                        id,
                    )
                }
                jdbc.query(
                    "UPDATE entity_edit_states SET updated_at='2020-01-01' " +
                        "WHERE design_system_version_id=? AND entity_type='order-fixture'",
                    fixture.draft,
                )
                jdbc.query(
                    "UPDATE journal_actions SET changed_at='2030-01-01' " +
                        "WHERE design_system_version_id=? AND action_id=?",
                    fixture.draft,
                    original,
                )
                exec("DROP FUNCTION journal_command_time()")
                exec(
                    requireNotNull(javaClass.getResource("/dsbuilder/ds/db/migration/V51__journal_action_order.sql"))
                        .readText(),
                )
                fun time(group: UUID): Instant = jdbc.read(
                    "SELECT changed_at FROM journal_actions " +
                        "WHERE design_system_version_id=? AND action_id=?",
                    fixture.draft,
                    group,
                ) {
                    it.getTimestamp(1).toInstant()
                }.single()
                val old = java.sql.Timestamp.valueOf("2020-01-01 00:00:00").toInstant()
                assertEquals(old, time(original))
                jdbc.query(
                    "UPDATE journal_actions SET revision=0 " +
                        "WHERE design_system_version_id=? AND action_id=?",
                    fixture.draft,
                    original,
                )
                jdbc.query("SELECT set_config('ds.journal_action_id',?,true)", next.toString())
                jdbc.query(
                    "UPDATE entity_edit_states SET revision=2 WHERE design_system_version_id=? " +
                        "AND entity_type='order-fixture' AND entity_id=?",
                    fixture.draft,
                    members.first(),
                )
                assertEquals(old, time(original))
                assertTrue(time(next) > old)
                val revision = jdbc.read(
                    "SELECT revision FROM journal_actions WHERE design_system_version_id=? " +
                        "AND action_id=?",
                    fixture.draft,
                    original,
                ) { it.getLong(1) }.single()
                assertNotEquals(0L, revision)
                jdbc.query("SELECT set_config('ds.journal_action_id',?,true)", original.toString())
                jdbc.query(
                    "UPDATE entity_edit_states SET revision=2 WHERE design_system_version_id=? " +
                        "AND entity_type='order-fixture' AND entity_id=?",
                    fixture.draft,
                    members.last(),
                )
                assertTrue(time(original) > old)
            }
        }
    }
}
