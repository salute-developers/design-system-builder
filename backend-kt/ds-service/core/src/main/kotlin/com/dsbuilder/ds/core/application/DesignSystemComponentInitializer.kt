package com.dsbuilder.ds.core.application

import java.util.UUID

/** Инициализирует компонентные конфигурации новой дизайн-системы. */
interface DesignSystemComponentInitializer {
    /** Создаёт исходные конфигурации для заранее импортированной меты до открытия первого черновика. */
    suspend fun initialize(designSystemId: UUID, composeReleaseId: UUID? = null, channel: String? = null)

    /** Создаёт новую ДС с закреплением выбранного Web Core. */
    suspend fun initializeNew(
        designSystemId: UUID,
        composeReleaseId: UUID?,
        channel: String?,
        webReleaseId: UUID?,
        webChannel: String?,
        platforms: SeedPlatforms,
    ) = initialize(designSystemId, composeReleaseId, channel)
}
