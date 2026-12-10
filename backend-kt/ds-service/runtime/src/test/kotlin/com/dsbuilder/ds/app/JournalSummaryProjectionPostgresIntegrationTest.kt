package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.JournalSummaryChange
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.data.ExposedDraftChangeRepository
import com.dsbuilder.ds.designsystems.data.designSystemDraftChangeHandler
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.themes.data.ThemeJournalCandidateProjection
import com.dsbuilder.ds.themes.data.themeDraftChangeHandlers
import com.dsbuilder.ds.themes.data.themeDraftChangePolicy
import com.dsbuilder.ds.tokens.data.tokenDraftChangeHandlers
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Подсчёт пакета не переносит значения участников, даже когда все значения различны. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalSummaryProjectionPostgresIntegrationTest {
    @Test
    fun `distinct grouped payloads collapse by source while singles retain exact snapshots`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val db = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            transaction(db = db) {
                val fixture = JournalProjectionSqlFixture(1003)
                val jdbc = BatchJdbc()
                val group = UUID.randomUUID()
                jdbc.query("SELECT set_config('ds.journal_action_id', ?, true)", group.toString())
                val first = fixture.value("[0]", "[1]")
                repeat(999) { fixture.value("[0]", "[${it + 2}]") }
                fixture.value("[9]", "[9]") // Невидимый участник не должен увеличивать агрегат.
                jdbc.query(
                    "INSERT INTO token_revisions(token_id,design_system_id,design_system_version_id," +
                        "version_sequence_number,name,type) SELECT token_id,design_system_id,?::uuid,1,name,'color' " +
                        "FROM token_revisions WHERE token_id=(SELECT token_id FROM token_values WHERE id=?)",
                    fixture.draft,
                    first,
                )
                jdbc.query("SELECT set_config('ds.journal_action_id', '', true)")
                fixture.value("[0]", "[1001]")
                fixture.value("[0]", "[1002]")
                val rows = mutableListOf<JournalSummaryChange>()
                val projection = ThemeJournalCandidateProjection()
                projection.visitSummary(fixture.scope) { rows.addAll(it) }
                val grouped = rows.filter { it.actionId == group }
                assertEquals(2, grouped.size)
                assertEquals(
                    mapOf<String?, Int>("color" to 1, "spacing" to 999),
                    grouped.associate { it.tokenType to it.count },
                )
                grouped.forEach {
                    assertNull(it.previous)
                    assertNull(it.current)
                }
                val singles = rows.filter { it.actionId == null }
                assertEquals(2, singles.size)
                assertEquals(setOf("[1001]", "[1002]"), singles.map { it.current?.get("value").toString() }.toSet())
                assertEquals(setOf("[0]"), singles.map { it.previous?.get("value").toString() }.toSet())
                val handlers = listOf(designSystemDraftChangeHandler()) +
                    themeDraftChangeHandlers() + tokenDraftChangeHandlers()
                val policies = listOf(themeDraftChangePolicy())
                val legacy = ExposedDraftChangeRepository(handlers, policies)
                val compact = ExposedDraftChangeRepository(handlers, policies, journalProjections = listOf(projection))
                runBlocking {
                    val owner = DesignSystemId(fixture.owner)
                    val actual = requireNotNull(compact.actionSummary(ProjectId("project"), false, owner, null))
                    assertEquals(legacy.actionSummary(ProjectId("project"), false, owner, null), actual)
                    assertEquals(4, actual.total)
                }
            }
        }
    }
}
