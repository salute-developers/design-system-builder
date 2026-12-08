package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.ComposeSeedCatalog
import com.dsbuilder.ds.core.application.ComposeSeedPage
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.seedResult
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Ограничивает выбор библиотекой, платформой и каналом даже при явном UUID. */
internal class ExposedComposeSeedCatalog(
    private val channel: String,
    val seed: ComposeComponentSeedResource,
    private val webChannel: String,
) : ComposeSeedCatalog {
    fun composeReleases(saved: String?) = RegisteredSeedReleases(seed.contents.libraryId, "compose", saved ?: channel)

    fun webReleases(saved: String?) = RegisteredSeedReleases("plasma-new-hope", "web", saved ?: webChannel)

    override fun webPage(after: UUID?, channel: String?) = webReleases(channel).page(after)

    override suspend fun <T : Any> withCreationSlot(wait: Boolean, block: suspend () -> T): T? =
        withSeedCreationSlot(wait, block)

    override fun tryStartProbe(): Boolean = TransactionManager.current().exec(
        "SELECT pg_try_advisory_xact_lock(hashtextextended('ds-builder:compose-seed-probe', 0))",
    ) { rows -> rows.next() && rows.getBoolean(1) } == true

    override fun page(after: UUID?, channel: String?): DsResult<ComposeSeedPage> = seedResult {
        composeReleases(channel).page(after)
    }
}
