package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.JournalSummaryChange
import com.dsbuilder.ds.designsystems.application.JournalActionSnapshot
import com.dsbuilder.ds.designsystems.domain.ChangeOperation
import com.dsbuilder.ds.designsystems.domain.JournalAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Сводка сохраняет предметные параметры, общие группы и безопасный отказ от индексного пути. */
class FoldedJournalSummaryTest {
    @Test
    fun `folded typography uses editor units and counts every independent field`() {
        val summary = summary()
        summary.add(
            listOf(
                change(
                    "typography",
                    3,
                    """{"value":[{"fontSize":"1rem","fontWeight":400,"lineHeight":20}]}""",
                    """{"value":[{"fontSize":16,"fontWeight":500,"lineHeight":24}]}""",
                ),
            ),
        )
        val page = requireNotNull(summary.page("typography"))
        assertEquals(6, page.total)
        assertEquals(6, page.sources?.get("typography"))
        assertEquals(setOf("typography"), page.affectedSources)
    }

    @Test
    fun `group shared with another type is counted once and retains all affected sources`() {
        val group = UUID.randomUUID()
        val action = JournalAction(
            "g_$group", true, "tenant", UUID.randomUUID(), null, setOf("themes"),
            null, Instant.EPOCH, ChangeOperation.UPDATED, JsonObject(emptyMap()),
        )
        val summary = FoldedJournalSummary(JournalActionSnapshot("snapshot", listOf(action), true), emptyList())
        summary.add(
            listOf(
                change(
                    "color",
                    100_000,
                    """{"value":["#000"]}""",
                    """{"value":["#fff"]}""",
                ).copy(actionId = group),
            ),
        )
        val page = requireNotNull(summary.page("colors"))
        assertEquals(1, page.total)
        assertEquals(1, page.sources?.get("colors"))
        assertEquals(1, page.sources?.get("themes"))
        assertEquals(setOf("themes", "colors"), page.affectedSources)
    }

    @Test
    fun `creation deletion and structural differences remain whole records`() {
        val summary = summary()
        summary.add(
            listOf(
                change("typography", 2, null, """{"value":[{"fontSize":16,"lineHeight":20}]}"""),
                change("shadow", 3, """{"value":["0 1 2 3 #000"]}""", null),
                change("shadow", 1, """{"value":["0 1 2 3 #000"]}""", """{"value":["0 1 2 3 #000","1 2 3 4 #fff"]}"""),
            ),
        )
        assertEquals(6, summary.page(null)?.total)
    }

    @Test
    fun `missing edit tracking keeps the legacy exact path`() {
        val summary = summary()
        summary.add(listOf(change("spacing", 1, """{"value":[1]}""", """{"value":[2]}""").copy(tracked = false)))
        assertNull(summary.page(null))
    }

    private fun summary() = FoldedJournalSummary(JournalActionSnapshot("snapshot", emptyList(), true), emptyList())

    private fun change(type: String, count: Int, before: String?, after: String?) = JournalSummaryChange(
        type,
        null,
        before?.let { Json.parseToJsonElement(it) as JsonObject },
        after?.let { Json.parseToJsonElement(it) as JsonObject },
        count,
        true,
    )
}
