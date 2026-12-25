package com.dsbuilder.ds.designsystems.application

/** Выбор действий журнала активного черновика для отмены одной командой. */
sealed interface JournalRevertSelection {
    /** Явно отмеченные действия, от одного до [MAX_REVERT_SELECTION_IDS]. */
    data class Ids(
        /** Идентификаторы действий снимка журнала. */
        val actionIds: List<String>,
    ) : JournalRevertSelection

    /**
     * Все действия фильтра списка во всём снимке: [source] — раздел журнала либо `null` для всех разделов;
     * [excludedActionIds] — снятые пользователем отметки, не более [MAX_REVERT_SELECTION_IDS].
     */
    data class Filter(val source: String?, val excludedActionIds: List<String>) : JournalRevertSelection

    /** Явно выбранные или исключённые идентификаторы. */
    fun actionIds(): List<String> = (this as? Ids)?.actionIds ?: (this as Filter).excludedActionIds

    /** Раздел выбора по фильтру; `null` — все разделы или явный выбор. */
    fun source(): String? = (this as? Filter)?.source
}

/** Предел явно выбранных и исключённых действий одного запроса. */
const val MAX_REVERT_SELECTION_IDS = 200
