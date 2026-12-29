package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Чтение тем для экспорта без записей; реализация в runtime через модуль тем. */
interface ExportedThemeReader {
    /**
     * Темы [tenantIds] дизайн-системы [designSystemId] с формой файла и хранимой формой значений, признаками и
     * палитрой. `409 DESIGN_SYSTEM_NOT_EXPORTABLE` — значение не помещается в форму файла или ссылка не раскрывается.
     */
    suspend fun read(
        context: DsRequestContext,
        designSystemId: UUID,
        tenantIds: List<UUID>,
        definitions: Map<UUID, ExportedDefinition>,
    ): DsResult<List<ExportedTenant>>

    /** Общий каталог палитры в форме `theme fetch`. */
    suspend fun palette(context: DsRequestContext): JsonObject
}
