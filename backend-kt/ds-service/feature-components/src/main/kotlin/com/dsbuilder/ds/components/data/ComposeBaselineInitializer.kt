package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ImportComponentConfig
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.data.withCoreReadScope
import java.util.UUID

/** Закрепляет Compose Core и проверяет импорт стартовых стилей в базовую версию. */
internal suspend fun ExposedComposeSeedCatalog.initializeComposeBaseline(
    designSystemId: UUID,
    composeReleaseId: UUID?,
    channel: String?,
) {
    val releases = composeReleases(channel)
    val baseline = componentDraft(designSystemId)[ComponentVersionBoundariesTable.id]
    val (releaseId, version) = releases.pin(baseline, composeReleaseId)
    val entries = seed.contents.entries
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
        attempt.composeSeedFailure(releases.channel, entries.size, version)
            ?: firstSeedProblem(designSystemId, baseline, "compose")?.let {
                it.composeSeedFailure(releases.channel, version)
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
