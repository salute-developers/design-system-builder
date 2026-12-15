package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadQuery
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.designsystems.domain.JOURNAL_SOURCES

/** Проверяет продолжение списка действий и выбирает страницу компактного снимка. */
@Suppress("ReturnCount") // Неверные параметры и позиция курсора отклоняются до выбора страницы.
internal fun JournalActionSnapshot.page(read: ModelReadQuery, source: String?): DsResult<JournalActionPage> {
    val size = journalPageSize(read, source)
        ?: return DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))
    val cursor = JournalActionCursor.decode(read.cursor, read.scope, snapshot, source).valueOr { return it }
    val position = if (cursor == null) {
        -1
    } else {
        actions.indexOfFirst {
            it.actionId == cursor.actionId && it.changedAt == cursor.changedAt
        }
    }
    if (cursor != null && position < 0) return DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))
    val selected = actions.asSequence().drop(position + 1)
        .filter { source == null || source in it.sources }.take(size + 1).toList()
    val items = selected.take(size)
    val next = items.lastOrNull()?.takeIf { selected.size > size }?.let {
        JournalActionCursor(it.changedAt, it.actionId, indexed).encode(read.scope, snapshot, source)
    }
    val counts = if (read.cursor == null) counts() else null
    return DsResult.Success(
        JournalActionPage(
            items,
            snapshot,
            next,
            actions.size.takeIf { read.cursor == null },
            counts,
            if (read.cursor == null && source != null) {
                actions.asSequence().filter { source in it.sources }.flatMap { it.sources }.toSet()
            } else {
                null
            },
        ),
    )
}

/** Единая проверка лимита и источника для общего и индексного путей. */
internal fun journalPageSize(read: ModelReadQuery, source: String?): Int? =
    (read.limit ?: 50).takeIf { it in 1..200 && (source == null || source in JOURNAL_SOURCES) }

/** Итоги источников используют те же компактные действия, что и список. */
internal fun JournalActionSnapshot.counts(): Map<String, Int> = JOURNAL_SOURCES.associateWith { key ->
    actions.count { key in it.sources }
}

/** Точный итог выбранного раздела; отсутствие сводки не означает пустой список. */
internal fun JournalActionPage.countFor(source: String?): Int? = if (source == null) total else sources?.get(source)

/** Добавляет итоги только того же снимка, сохраняя строки и курсор выбранной страницы. */
internal fun DsResult<JournalActionPage>.withSummary(summary: JournalActionPage?): DsResult<JournalActionPage> = when {
    this !is DsResult.Success || summary == null -> this
    value.snapshot != summary.snapshot -> DsResult.Failure(DsFailure.Conflict("JOURNAL_SNAPSHOT_STALE"))
    else -> copy(
        value = value.copy(total = summary.total, sources = summary.sources, affectedSources = summary.affectedSources),
    )
}
