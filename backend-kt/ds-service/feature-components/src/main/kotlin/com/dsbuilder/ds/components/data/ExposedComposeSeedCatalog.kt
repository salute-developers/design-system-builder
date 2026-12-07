package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.ComposeSeedCatalog
import com.dsbuilder.ds.core.application.ComposeSeedPage
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsResult
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Ограничивает выбор библиотекой, платформой и каналом даже при явном UUID. */
internal class ExposedComposeSeedCatalog(
    val channel: String,
    val seed: ComposeComponentSeedResource,
    private val webChannel: String,
) : ComposeSeedCatalog {
    private val releases by lazy {
        val core = seed.contents.core
        RegisteredSeedReleases(core.getValue("libraryId"), core.getValue("platform"), channel)
    }

    fun selected(id: UUID?) = releases.selected(id)

    fun webReleases(saved: String?) = RegisteredSeedReleases("plasma-new-hope", "web", saved ?: webChannel)

    override fun webPage(after: UUID?, channel: String?) = webReleases(channel).page(after)

    override fun awaitCreationSlot() {
        TransactionManager.current().exec(
            "SELECT pg_advisory_xact_lock(hashtextextended('ds-builder:compose-create', 0))",
        ) {}
    }

    override fun tryStartProbe(): Boolean = TransactionManager.current().exec(
        "SELECT pg_try_advisory_xact_lock(hashtextextended('ds-builder:compose-seed-probe', 0))",
    ) { rows -> rows.next() && rows.getBoolean(1) } == true

    fun forChannel(saved: String?) = if (saved == null || saved == channel) {
        this
    } else {
        ExposedComposeSeedCatalog(
            saved,
            seed,
            webChannel,
        )
    }

    override fun page(after: UUID?, channel: String?): DsResult<ComposeSeedPage> = try {
        forChannel(channel).releases.page(after)
    } catch (error: DesignSystemInitializationException) {
        DsResult.Failure(error.failure)
    }
}
