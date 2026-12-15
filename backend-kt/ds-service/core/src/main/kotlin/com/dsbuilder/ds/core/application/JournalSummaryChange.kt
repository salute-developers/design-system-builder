package com.dsbuilder.ds.core.application

import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Точные одинаковые отличия для подсчёта без загрузки предметных адресов и авторов. */
data class JournalSummaryChange(
    /** Вид токена на выбранной границе. */
    val tokenType: String?,
    /** Общая группа либо самостоятельные отличия. */
    val actionId: UUID?,
    /** Значения и координаты самостоятельных отличий; для пакета не передаются. */
    val previous: JsonObject?,
    /** Значения после той же политики видимости; для пакета не передаются. */
    val current: JsonObject?,
    /** Число видимых участников пакета этого типа либо одинаковых самостоятельных отличий. */
    val count: Int,
    /** У всех адресов есть ненулевая редакция для индексного чтения страницы. */
    val tracked: Boolean,
)
