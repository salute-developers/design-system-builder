package com.dsbuilder.ds.designsystems.application

import kotlinx.serialization.json.JsonElement
import java.util.UUID

/** Значение темы: форма файла `theme fetch` и хранимая форма, если она отличается. */
data class ExportedValue(
    /** Определение. */
    val tokenId: UUID,
    /** Платформа. */
    val platform: String,
    /** Режим. */
    val mode: String?,
    /** Значение в форме файла. */
    val file: JsonElement,
    /** Хранимая форма для `tenant.json.stored` или `null`. */
    val stored: JsonElement?,
    /** Нативное значение задано отдельно от web. */
    val overridden: Boolean,
    /** Подтема отвязана от режимов. */
    val detached: Boolean,
)
