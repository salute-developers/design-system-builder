package com.dsbuilder.ds.themes.application

/** Признаки значения темы. */
data class ArchivedValueFlags(
    /** Нативное значение задано отдельно от web. */
    val overridden: Boolean,
    /** Подтема отвязана от режимов. */
    val detached: Boolean,
)
