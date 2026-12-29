package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import java.util.UUID

/**
 * Создаёт определения архива в существующей дизайн-системе внутри транзакции импорта тем: расположение по умолчанию,
 * журнал создания и начальные значения новых определений во всех её темах, как при создании токена в редакторе.
 */
interface ImportedDefinitionWriter {
    /** Блокирует мутации дизайн-системы [designSystemId] для всех её тем до проверок и записи импорта. */
    suspend fun lock(designSystemId: UUID)

    /** Создаёт [definitions] и возвращает имя определения в нижнем регистре → UUID. */
    suspend fun create(
        context: DsRequestContext,
        designSystemId: UUID,
        definitions: List<ImportedTokenDefinition>,
    ): Map<String, UUID>

    /** Пересчитывает тип цветовых семейств, затронутых значениями тем [tenantIds]. */
    suspend fun syncFamilies(designSystemId: UUID, tenantIds: Collection<UUID>)
}
