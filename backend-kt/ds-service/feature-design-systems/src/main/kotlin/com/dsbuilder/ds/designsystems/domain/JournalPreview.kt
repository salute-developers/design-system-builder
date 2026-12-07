package com.dsbuilder.ds.designsystems.domain

import kotlinx.serialization.json.JsonElement

/** Одно сравнение параметра для компактной строки списка. */
data class JournalPreview(
    /** Путь параметра в нормализованном представлении редактора. */
    val path: String,
    /** Значение до правки. */
    val before: JsonElement?,
    /** Значение после правки. */
    val after: JsonElement?,
    /** Предметное название параметра; null сохраняет общие подписи полей. */
    val label: String? = null,
)
