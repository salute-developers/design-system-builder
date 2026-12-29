package com.dsbuilder.ds.designsystems.application

import java.time.Instant
import java.util.UUID

/** Определение для `meta.json` в полях `theme fetch`. */
data class ExportedDefinition(
    /** UUID определения. */
    val id: UUID,
    /** Имя без режима. */
    val name: String,
    /** Тип. */
    val type: String,
    /** Подпись. */
    val displayName: String?,
    /** Описание. */
    val description: String?,
    /** Активность. */
    val enabled: Boolean,
    /** Создание. */
    val createdAt: Instant,
    /** Изменение. */
    val updatedAt: Instant,
)
