package com.dsbuilder.ds.designsystems

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.designsystems.application.JournalActionPage
import com.dsbuilder.ds.designsystems.application.countFor
import com.dsbuilder.ds.designsystems.application.withSummary
import com.dsbuilder.ds.designsystems.domain.ChangeOperation
import com.dsbuilder.ds.designsystems.domain.JournalAction
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Не позволяет смешивать строки страницы и итоги разных снимков. */
class JournalActionPagingTest {
    private val item = JournalAction(
        "single", false, "token-value", UUID.randomUUID(), null, setOf("colors"),
        null, Instant.EPOCH, ChangeOperation.UPDATED, JsonObject(emptyMap()),
    )
    private val page = JournalActionPage(listOf(item), "draft/1", "next", null, null)
    private val summary = JournalActionPage(
        emptyList(),
        "draft/1",
        null,
        2,
        mapOf("colors" to 2),
        setOf("colors", "palette"),
    )

    @Test
    fun `summary keeps loaded items and continuation cursor from the same snapshot`() {
        val result = DsResult.Success(page).withSummary(summary)
        assertEquals(
            DsResult.Success(
                page.copy(total = 2, sources = summary.sources, affectedSources = summary.affectedSources),
            ),
            result,
        )
    }

    @Test
    fun `summary of another snapshot is rejected instead of mixing rows and totals`() {
        assertEquals(
            DsResult.Failure(DsFailure.Conflict("JOURNAL_SNAPSHOT_STALE")),
            DsResult.Success(page).withSummary(summary.copy(snapshot = "draft/2")),
        )
        val failure = DsResult.Failure(DsFailure.NotFound)
        assertEquals(failure, failure.withSummary(summary))
        assertEquals(DsResult.Success(page), DsResult.Success(page).withSummary(null))
    }

    @Test
    fun `missing summary does not mean an empty source`() {
        assertNull(page.countFor(null))
        assertNull(page.countFor("colors"))
        assertEquals(2, summary.countFor(null))
        assertEquals(0, summary.copy(sources = mapOf("colors" to 0)).countFor("colors"))
    }
}
