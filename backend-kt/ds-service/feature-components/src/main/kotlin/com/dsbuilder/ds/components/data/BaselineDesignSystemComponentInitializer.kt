package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.core.application.SeedPlatforms
import java.util.UUID

/** Заполняет выбранные платформы до открытия черновика, используя штатный импортёр Compose. */
internal class BaselineDesignSystemComponentInitializer(
    private val web: GeneratedDesignSystemComponentInitializer,
    private val catalog: ExposedComposeSeedCatalog,
) : DesignSystemComponentInitializer {
    override suspend fun initialize(designSystemId: UUID, composeReleaseId: UUID?, channel: String?) {
        web.initialize(designSystemId)
        catalog.initializeComposeBaseline(designSystemId, composeReleaseId, channel)
    }

    override suspend fun initializeNew(
        designSystemId: UUID,
        composeReleaseId: UUID?,
        channel: String?,
        webReleaseId: UUID?,
        webChannel: String?,
        platforms: SeedPlatforms,
    ) {
        if (platforms.web) {
            web.initializeWebBaseline(catalog.webReleases(webChannel), designSystemId, webReleaseId)
        }
        if (platforms.compose) catalog.initializeComposeBaseline(designSystemId, composeReleaseId, channel)
    }
}
