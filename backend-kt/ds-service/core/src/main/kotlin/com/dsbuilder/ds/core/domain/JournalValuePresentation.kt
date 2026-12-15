package com.dsbuilder.ds.core.domain

/** Предметное представление значения в строках журнала. */
data class JournalValuePresentation(
    /** null означает одну структурную запись с отменой целиком. */
    val fields: List<JournalValueField>?,
)
