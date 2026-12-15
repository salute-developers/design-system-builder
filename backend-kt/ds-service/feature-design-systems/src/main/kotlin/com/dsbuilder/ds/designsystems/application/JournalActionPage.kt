package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.designsystems.domain.JournalAction

/** Ограниченная страница списка действий. */
data class JournalActionPage(
    /** Действия выбранного источника. */
    val items: List<JournalAction>,
    /** Снимок для продолжения и открытия подробностей. */
    val snapshot: String,
    /** Продолжение выбранного списка. */
    val nextCursor: String?,
    /** Точный общий итог только для первой страницы. */
    val total: Int?,
    /** Точные итоги по источникам только для первой страницы. */
    val sources: Map<String, Int>?,
    /** Все разделы участников выбранных действий, включая пакеты вне фильтра; только первая страница. */
    val affectedSources: Set<String>? = null,
)
