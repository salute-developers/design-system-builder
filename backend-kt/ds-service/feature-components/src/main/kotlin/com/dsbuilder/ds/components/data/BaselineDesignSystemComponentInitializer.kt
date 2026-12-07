package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ImportComponentConfig
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.data.withCoreReadScope
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Заполняет обе платформы до открытия черновика, используя штатный импортёр Compose. */
internal class BaselineDesignSystemComponentInitializer(
    private val web: GeneratedDesignSystemComponentInitializer,
    private val catalog: ExposedComposeSeedCatalog,
) : DesignSystemComponentInitializer {
    override suspend fun initialize(designSystemId: UUID, composeReleaseId: UUID?, channel: String?) {
        web.initialize(designSystemId)
        seedCompose(designSystemId, composeReleaseId, channel)
    }

    override suspend fun initializeNew(
        designSystemId: UUID,
        composeReleaseId: UUID?,
        channel: String?,
        webReleaseId: UUID?,
        webChannel: String?,
    ) {
        WebBaselineInitializer(web, catalog.webReleases(webChannel)).initialize(designSystemId, webReleaseId)
        seedCompose(designSystemId, composeReleaseId, channel)
    }

    private suspend fun seedCompose(designSystemId: UUID, composeReleaseId: UUID?, channel: String?) {
        val tx = TransactionManager.current()
        val selectedCatalog = catalog.forChannel(channel)
        val (releaseId, version) = selectedCatalog.selected(composeReleaseId)
        val validation = ComposeSeedImportValidation(selectedCatalog.channel)
        val baseline = componentDraft(designSystemId)[ComponentVersionBoundariesTable.id]
        tx.exec(
            "INSERT INTO design_system_version_core_releases(version_id, platform, release_id, selection_mode) " +
                "VALUES (?, 'compose', ?, 'pinned')",
            listOf(UUIDColumnType() to baseline, UUIDColumnType() to releaseId),
        )
        val entries = catalog.seed.contents.entries
        val failure = withCoreReadScope(designSystemId, baseline) {
            val attempt = ComponentConfigImporter().import(
                ImportComponentConfig(
                    designSystemId,
                    "compose",
                    ImportComponentConfig.Meta("sdds_serv", "baseline"),
                    false,
                    entries,
                ),
            )
            validation.importFailure(attempt, entries.size, version)
                ?: ExposedCompatibilityChecker().firstSeedProblem(designSystemId, baseline, "compose")?.let {
                    validation.compatibilityFailure(version, it)
                }
        }
        if (composeReleaseId == null && failure is DsFailure.Unprocessable &&
            failure.code == "COMPOSE_SEED_CORE_INCOMPATIBLE"
        ) {
            val details = failure.fields + ("nextCursor" to releaseId.toString())
            throw DesignSystemInitializationException(failure.copy(fields = details))
        }
        failure?.let { throw DesignSystemInitializationException(it) }
    }
}
