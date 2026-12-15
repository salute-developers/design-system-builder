package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.JournalSummaryChange
import com.dsbuilder.ds.core.application.JournalValuePresenter
import com.dsbuilder.ds.designsystems.application.JournalActionPage
import com.dsbuilder.ds.designsystems.application.JournalActionSnapshot
import com.dsbuilder.ds.designsystems.domain.JOURNAL_SOURCES
import com.dsbuilder.ds.designsystems.domain.draftValueDisplayPaths
import com.dsbuilder.ds.designsystems.domain.journalSource

/** Считает целые группы и самостоятельные поля без создания строк списка на весь журнал. */
internal class FoldedJournalSummary(
    private val other: JournalActionSnapshot,
    private val presenters: List<JournalValuePresenter>,
) {
    private val groups = other.actions.filter { it.grouped }
        .associate { it.actionId to it.sources.toMutableSet() }.toMutableMap()
    private val singles = JOURNAL_SOURCES.associateWith { source ->
        other.actions.count { !it.grouped && source in it.sources }
    }.toMutableMap()
    private var tracked = other.indexed

    fun add(batch: List<JournalSummaryChange>) {
        for (change in batch) {
            tracked = tracked && change.tracked
            val source = journalSource("token-value", change.tokenType)
            if (change.actionId != null) {
                groups.getOrPut("g_${change.actionId}") { mutableSetOf() }.add(source)
            } else {
                val presentation = presenters.firstNotNullOfOrNull {
                    it.present(change.tokenType, change.previous, change.current)
                }
                val fields = if (presentation == null) {
                    draftValueDisplayPaths(change.previous, change.current, change.tokenType)?.size ?: 1
                } else {
                    presentation.fields?.size ?: 1
                }
                val count = Math.multiplyExact(change.count, fields)
                singles[source] = Math.addExact(singles.getValue(source), count)
            }
        }
    }

    fun page(source: String?): JournalActionPage? {
        if (!tracked) return null
        val counts = singles.mapValues { (key, value) -> Math.addExact(value, groups.count { key in it.value }) }
        val affected = source?.let {
            groups.values.filter { source in it }.flatten().toSet() +
                if (singles.getValue(source) > 0) setOf(source) else emptySet()
        }
        return JournalActionPage(
            emptyList(),
            other.snapshot,
            null,
            Math.addExact(singles.values.fold(0, Math::addExact), groups.size),
            counts,
            affected,
        )
    }
}
