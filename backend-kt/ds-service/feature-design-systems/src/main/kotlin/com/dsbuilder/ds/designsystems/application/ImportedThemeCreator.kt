package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import java.util.UUID

/** Создаёт тему архива в транзакции импорта, используя окончательные UUID определений. */
fun interface ImportedThemeCreator {
    /** Проверяет данные `tenant.json` темы [tenant] до открытия транзакции импорта. */
    fun validate(tenant: ParsedArchiveTenant): DsResult<Unit> = DsResult.Success(Unit)

    /**
     * Записывает тему [tenant] с палитрой, признаками и значениями внутри транзакции вызывающего сценария.
     * [tokenIds] — имя определения в нижнем регистре → UUID определения дизайн-системы.
     */
    suspend fun create(
        context: DsRequestContext,
        designSystemId: UUID,
        tenant: ParsedArchiveTenant,
        tokenIds: Map<String, UUID>,
    ): DsResult<UUID>
}
