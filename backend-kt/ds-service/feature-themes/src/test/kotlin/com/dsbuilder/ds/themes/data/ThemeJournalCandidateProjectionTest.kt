package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.application.DraftChangeCandidate
import com.dsbuilder.ds.core.application.DraftChangePolicy
import com.dsbuilder.ds.core.application.JournalCandidateExclusionPolicy
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ThemeJournalCandidateProjectionTest {
    @Test
    fun `early exclusion permission does not prove equivalence of a complete SQL summary`() {
        val policy = object : DraftChangePolicy, JournalCandidateExclusionPolicy {
            override fun permits(exclusion: String) = true
            override fun visible(versionId: UUID, candidates: List<DraftChangeCandidate>): List<DraftChangeCandidate> =
                emptyList()
        }
        val projection = ThemeJournalCandidateProjection()
        assertTrue(projection.supports(listOf(policy)))
        assertFalse(projection.supportsSummary(listOf(policy)))
        assertFalse(projection.supportsSummary(listOf(themeDraftChangePolicy(), policy)))
        assertTrue(projection.supportsSummary(listOf(themeDraftChangePolicy())))
        assertFalse(projection.supportsSummary(emptyList()))
    }
}
