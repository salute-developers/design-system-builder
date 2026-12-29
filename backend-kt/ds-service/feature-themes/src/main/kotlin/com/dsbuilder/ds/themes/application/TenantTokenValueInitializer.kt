package com.dsbuilder.ds.themes.application

import com.dsbuilder.ds.themes.domain.Tenant
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import java.util.UUID

/** Инициализирует значения токенов для только что созданной темы. */
interface TenantTokenValueInitializer {
    /**
     * Создаёт начальный набор значений для [tenant]: значения профиля, которые [values] заменяют для своих комбинаций
     * `tokenId + platform + mode`. Возвращает `false` и ничего не записывает, если среди [values] есть токен не из
     * дизайн-системы темы.
     */
    suspend fun initialize(tenant: Tenant, values: List<TenantTokenValueInput> = emptyList()): Boolean

    /** То же, что [initialize], с признаками [flags] переданных значений темы из архива. */
    suspend fun initialize(
        tenant: Tenant,
        values: List<TenantTokenValueInput>,
        flags: Map<TenantValueKey, ArchivedValueFlags>,
    ): Boolean = initialize(tenant, values)

    /**
     * Записывает существующей теме [tenantId] начальные значения новых определений [tokenIds]: те же, что получила
     * бы новая тема, с базовыми значениями создания. Существующие значения темы не меняются.
     */
    suspend fun initializeTokens(tenantId: UUID, designSystemId: UUID, tokenIds: Set<UUID>) = Unit

    /** Досоздаёт строки общей палитры, из которых копируется шаблон палитры новой темы. */
    suspend fun preparePalette() = Unit
}
