package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.designsystems.domain.JournalAction

/** Расчёт состава отмены выбора: выбранные действия, связанные с ними и признак неотменяемости. */
data class JournalRevertSelectionPlan(
    /** Редакция черновика, на которой посчитан состав; команда отправляется с ней. */
    val draftRevision: Long,
    /** Хэш состава и признака неотменяемости; команда сверяет его под блокировкой. */
    val fingerprint: String,
    /** Число выбранных действий после применения фильтра и исключений. */
    val selectedCount: Int,
    /** Все связанные действия, которые будут отменены вместе с выбранными, в порядке журнала. */
    val related: List<JournalAction>,
    /** Разделы всех действий состава. */
    val affectedSources: Set<String>,
    /** Код неустранимого отказа или `null`, если состав можно отменить. */
    val blockedReason: String?,
)
