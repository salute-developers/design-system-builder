package com.dsbuilder.ds.designsystems.application

import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Тема для архива. */
data class ExportedTenant(
    /** UUID темы. */
    val id: UUID,
    /** Имя темы. */
    val name: String,
    /** Описание темы. */
    val description: String?,
    /** Профиль цвета в форме `ColorConfigurationDto`. */
    val colorConfiguration: JsonObject,
    /** Палитра темы в форме архива; `null` — у темы нет своей копии палитры. */
    val palette: JsonObject?,
    /** Значения темы. */
    val values: List<ExportedValue>,
)
