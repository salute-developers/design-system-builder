package com.dsbuilder.ds.designsystems.application

import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Данные дизайн-системы для записи архива в раскладке `theme fetch`. */
data class DesignSystemArchive(
    /** Дизайн-система. */
    val designSystemId: UUID,
    /** Все определения дизайн-системы. */
    val definitions: List<ExportedDefinition>,
    /** Экспортируемые темы. */
    val tenants: List<ExportedTenant>,
    /** Общий каталог палитры в форме `theme fetch`: оттенок → ступень → HEX. */
    val palette: JsonObject,
)
