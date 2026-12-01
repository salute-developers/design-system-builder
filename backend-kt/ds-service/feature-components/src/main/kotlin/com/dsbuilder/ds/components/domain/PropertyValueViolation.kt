package com.dsbuilder.ds.components.domain

/** Нарушение правила значения свойства `enum`. */
sealed interface PropertyValueViolation {
    /** Имя свойства. */
    val property: String

    /** Допустимые значения свойства. */
    val allowed: List<String>

    /** Литерал не входит в список допустимых значений. */
    data class NotInEnum(
        override val property: String,
        /** Переданный литерал; `null` — литерала нет. */
        val value: String?,
        override val allowed: List<String>,
    ) : PropertyValueViolation

    /** Значение `enum` — только литерал: [field] (`tokenId`, `alpha`, `adjustment`, `states`) недопустимо. */
    data class LiteralOnly(
        override val property: String,
        /** Недопустимое поле значения. */
        val field: String,
        override val allowed: List<String>,
    ) : PropertyValueViolation
}
