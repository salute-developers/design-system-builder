package com.dsbuilder.ds.app

import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Проверяет миграцию и принадлежность адресов на настоящем PostgreSQL. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionMembershipPostgresIntegrationTest {
    @Test
    fun `membership follows actual revisions and survives rollback and connection reuse`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
                connection.autoCommit = false
                connection.createStatement().use { statement ->
                    statement.execute("CREATE SCHEMA membership_test")
                    statement.execute("SET search_path TO membership_test")
                    statement.execute("CREATE TABLE design_system_versions(id uuid PRIMARY KEY)")
                    statement.execute(
                        """CREATE TABLE entity_edit_states(
                            design_system_version_id uuid NOT NULL,
                            entity_type text NOT NULL,
                            entity_id uuid NOT NULL,
                            revision bigint NOT NULL,
                            updated_at timestamp NOT NULL DEFAULT now(),
                            PRIMARY KEY(design_system_version_id, entity_type, entity_id)
                        )""",
                    )
                    statement.execute("CREATE TABLE appearance_variations(id uuid PRIMARY KEY)")
                    statement.execute(
                        """CREATE TABLE appearance_revisions(
                            root_variation_id uuid CONSTRAINT ar_root_axis_fk REFERENCES appearance_variations(id),
                            color_scheme_variation_id uuid CONSTRAINT ar_color_axis_fk REFERENCES appearance_variations(id)
                        )""",
                    )
                    val sql = requireNotNull(
                        javaClass.getResource("/dsbuilder/ds/db/migration/V43__journal_action_membership.sql"),
                    ).readText()
                    statement.execute(sql)
                    statement.execute(
                        requireNotNull(
                            javaClass.getResource("/dsbuilder/ds/db/migration/V44__journal_action_origins.sql"),
                        ).readText(),
                    )
                }
                val version = UUID.randomUUID()
                val entity = UUID.randomUUID()
                val action = UUID.randomUUID()
                connection.update("INSERT INTO design_system_versions VALUES (?)", version)
                connection.update("SELECT set_config('ds.journal_action_id', ?, true)", action.toString())
                connection.update(
                    "INSERT INTO entity_edit_states(design_system_version_id, entity_type, entity_id, revision) " +
                        "VALUES (?, 'token-value', ?, 0)",
                    version,
                    entity,
                )
                assertNull(connection.membership(entity))
                assertEquals(0, connection.actionCount())
                connection.update("UPDATE entity_edit_states SET revision = 1 WHERE entity_id = ?", entity)
                assertEquals(action, connection.membership(entity))
                val first = connection.actionRevision(action)
                connection.update("UPDATE entity_edit_states SET revision = 2 WHERE entity_id = ?", entity)
                assertEquals(first, connection.actionRevision(action))
                connection.commit()

                connection.update("UPDATE journal_actions SET created_at=timestamp '2000-01-01'")
                connection.update("UPDATE entity_edit_states SET updated_at=timestamp '2001-01-01'")
                connection.createStatement().use { statement ->
                    statement.execute(
                        requireNotNull(
                            javaClass.getResource("/dsbuilder/ds/db/migration/V45__color_token_creation_action.sql"),
                        ).readText(),
                    )
                    statement.executeQuery(
                        "SELECT changed_at=timestamp '2001-01-01' FROM journal_actions",
                    ).use { rows ->
                        assertTrue(rows.next())
                        assertTrue(rows.getBoolean(1))
                    }
                }
                connection.commit()

                // После COMMIT локальный контекст пакета очищен даже на том же JDBC-соединении.
                connection.update("UPDATE entity_edit_states SET revision = 3 WHERE entity_id = ?", entity)
                assertNull(connection.membership(entity))
                connection.rollback()
                assertEquals(action, connection.membership(entity))
                val beforeTransfer = connection.actionRevision(action)
                val next = UUID.randomUUID()
                connection.update("SELECT set_config('ds.journal_action_id', ?, true)", next.toString())
                connection.update("UPDATE entity_edit_states SET revision = 3 WHERE entity_id = ?", entity)
                assertEquals(next, connection.membership(entity))
                assertNotEquals(beforeTransfer, connection.actionRevision(action))
                connection.rollback()
                assertEquals(1, connection.actionCount())
                assertEquals(action, connection.membership(entity))
                connection.update("DELETE FROM entity_edit_states WHERE entity_id = ?", entity)
                assertNotEquals(beforeTransfer, connection.actionRevision(action))
                connection.rollback()
                connection.update("DELETE FROM entity_edit_states WHERE entity_id = ?", entity)
                val emptyRevision = connection.actionRevision(action)
                connection.commit()
                connection.update("SELECT set_config('ds.journal_action_id', ?, true)", action.toString())
                connection.update(
                    "INSERT INTO entity_edit_states(design_system_version_id,entity_type,entity_id,revision) " +
                        "VALUES (?,'token-value',?,1)",
                    version,
                    entity,
                )
                assertEquals(action, connection.membership(entity))
                assertNotEquals(emptyRevision, connection.actionRevision(action))
                connection.commit()
            }
        }
    }

    private fun Connection.update(sql: String, vararg arguments: Any) {
        prepareStatement(sql).use { statement ->
            arguments.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
            statement.execute()
        }
    }

    private fun Connection.membership(entity: UUID): UUID? =
        prepareStatement("SELECT journal_action_id FROM entity_edit_states WHERE entity_id = ?").use { statement ->
            statement.setObject(1, entity)
            statement.executeQuery().use { rows ->
                check(rows.next())
                rows.getObject(1, UUID::class.java)
            }
        }

    private fun Connection.actionRevision(action: UUID): Long =
        prepareStatement("SELECT revision FROM journal_actions WHERE action_id = ?").use { statement ->
            statement.setObject(1, action)
            statement.executeQuery().use { rows ->
                check(rows.next())
                rows.getLong(1)
            }
        }

    private fun Connection.actionCount(): Int =
        createStatement().use { statement ->
            statement.executeQuery("SELECT count(*) FROM journal_actions").use { rows ->
                check(rows.next())
                rows.getInt(1)
            }
        }
}
