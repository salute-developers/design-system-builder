package com.dsbuilder.ds.designsystems.domain

import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Подключение самостоятельного стиля или вариации в записях до появления метаданных пакета. */
data class JournalRelatedSubject(
    /** Тип связанной записи. */
    val entityType: String,
    /** Устойчивый адрес связанной записи. */
    val entityId: UUID,
    /** Только предметные имена и ссылки для подписи строки. */
    val subject: JsonObject,
)
