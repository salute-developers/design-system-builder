package com.dsbuilder.ds.components.domain

/** Значение свойства в том виде, в каком его пишет путь записи: литерал и признаки, недопустимые у `enum`. */
data class StoredPropertyValue(
    /** Литерал значения; `null` — литерала нет. */
    val value: String?,
    /** Значение ссылается на токен. */
    val tokenReference: Boolean = false,
    /** Прозрачность цвета. */
    val alpha: String? = null,
    /** Поправка значения. */
    val adjustment: String? = null,
    /** Значение задано для непустого набора состояний. */
    val states: Boolean = false,
)
