package com.dsbuilder.ds.core.domain

import kotlinx.serialization.json.JsonElement

/** Параметр значения редактора и соответствующие ему пути предметной отмены. */
data class JournalValueField(
    /** Устойчивый ключ отображаемого параметра. */
    val id: String,
    /** Название параметра редактора. */
    val label: String,
    /** Отображаемое прежнее значение. */
    val before: JsonElement?,
    /** Отображаемое новое значение. */
    val after: JsonElement?,
    /** Пустой набор требует отмены записи целиком. */
    val revertPaths: Set<String>,
)
