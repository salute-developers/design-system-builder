package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.data.BatchJdbc
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.io.File
import java.util.UUID
import kotlin.system.measureNanoTime
import kotlin.test.assertEquals

/** Сравнивает одинаковую запись редакций с V34 и без неё только в синтетической БД после HTTP-замеров. */
internal fun measureJournalWrites(db: Database, fixture: JournalProjectionSqlFixture, size: Int, report: File) {
    val ids = transaction(db = db) {
        BatchJdbc().read("SELECT id FROM token_values WHERE design_system_id=? ORDER BY id LIMIT 10", fixture.owner) {
            it.getObject(1, UUID::class.java)
        }
    }
    for (variant in listOf("current", "without-journal-membership")) {
        if (variant == "without-journal-membership") transaction(db = db) { removeJournalMembership() }
        for (count in listOf(1, 10)) {
            val samples = List(25) { index ->
                measureNanoTime {
                    transaction(db = db) {
                        val jdbc = BatchJdbc()
                        if (variant == "current") {
                            val group = if (count > 1) UUID.randomUUID().toString() else ""
                            jdbc.query("SELECT set_config('ds.journal_action_id', ?, true)", group)
                        }
                        val selected = jdbc.uuids(ids.take(count))
                        val removed = jdbc.read(
                            "DELETE FROM token_value_revisions WHERE design_system_version_id=? " +
                                "AND token_value_id=ANY(?) RETURNING token_value_id",
                            fixture.draft, selected,
                        ) { it.getObject(1, UUID::class.java) }
                        val inserted = jdbc.read(
                            """
                            INSERT INTO token_value_revisions(token_value_id,design_system_id,design_system_version_id,
                                version_sequence_number,value)
                            SELECT id,design_system_id,?::uuid,1,?::jsonb FROM token_values
                            WHERE id=ANY(?) RETURNING token_value_id
                            """.trimIndent(),
                            fixture.draft, "[${3 + index % 2}]", selected,
                        ) { it.getObject(1, UUID::class.java) }
                        assertEquals(count * 2, removed.size + inserted.size)
                    }
                } / 1_000_000.0
            }.sorted()
            report.appendText(
                "$size $variant write-$count median=${samples[12]} p95=${samples[23]} ms; " +
                    "subject rows=${count * 2}\n",
            )
        }
    }
}

private fun removeJournalMembership() {
    val jdbc = BatchJdbc()
    jdbc.query("DROP TRIGGER entity_edit_states_journal_action ON entity_edit_states")
    jdbc.query("DROP FUNCTION track_journal_action_membership()")
    jdbc.query("ALTER TABLE entity_edit_states DROP COLUMN journal_action_id CASCADE")
    jdbc.query("ALTER TABLE entity_edit_states DROP COLUMN journal_subject_key CASCADE")
    jdbc.query("ALTER TABLE entity_edit_states DROP COLUMN creation_action_id CASCADE")
    jdbc.query("DROP TABLE journal_actions")
}
