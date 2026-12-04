package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsResult
import java.util.UUID

/** Создаёт тему в транзакции импорта, используя окончательные UUID определений. */
fun interface ImportedThemeCreator {
    /** Записывает тему внутри транзакции вызывающего сценария. */
    suspend fun create(
        context: com.dsbuilder.ds.core.application.DsRequestContext,
        designSystemId: UUID,
        name: String,
        values: List<ImportedTokenValue>,
        tokenIds: Map<String, UUID>,
    ): DsResult<UUID>
}
