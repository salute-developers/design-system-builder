package com.dsbuilder.ds.components.domain

/** Объявление свойства, которое нужно правилам значения `enum`: имя, тип и список допустимых значений. */
data class PropertyDefinition(
    /** Имя свойства. */
    val name: String,
    /** Тип свойства в словаре ds-service. */
    val type: String,
    /** Упорядоченный список допустимых значений; есть только у `enum`. */
    val enumValues: List<String>?,
)
