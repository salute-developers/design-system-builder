package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ComponentConfigRepository
import com.dsbuilder.ds.components.application.ImportComponentConfig
import com.dsbuilder.ds.components.domain.ComponentConfigImportResult
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.data.withCoreReadScope
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Заполняет обе платформы до открытия черновика, используя штатный импортёр Compose. */
internal class BaselineDesignSystemComponentInitializer(
    private val web: GeneratedDesignSystemComponentInitializer,
) : DesignSystemComponentInitializer {
    override suspend fun initialize(designSystemId: UUID) {
        web.initialize(designSystemId)
        val tx = TransactionManager.current()
        val core = ComposeComponentSeedResource.core
        val release = tx.exec(
            "SELECT id FROM core_releases WHERE library_id = ? AND platform::text = ? " +
                "AND version = ? AND meta_sha256 = ?",
            listOf("libraryId", "platform", "version", "apiMetaSha256").map { TextColumnType() to core.getValue(it) },
        ) { rows -> if (rows.next()) rows.getObject(1, UUID::class.java) else null }
            ?: missingCore()
        val baseline = componentDraft(designSystemId)[ComponentVersionBoundariesTable.id]
        tx.exec(
            "INSERT INTO design_system_version_core_releases(version_id, platform, release_id, selection_mode) " +
                "VALUES (?, 'compose', ?, 'pinned')",
            listOf(UUIDColumnType() to baseline, UUIDColumnType() to release),
        )
        val entries = ComposeComponentSeedResource.entries
        val attempt = withCoreReadScope(designSystemId, baseline) {
            ComponentConfigImporter().import(
                ImportComponentConfig(
                    designSystemId,
                    "compose",
                    ImportComponentConfig.Meta("sdds_serv", "baseline"),
                    false,
                    entries,
                ),
            )
        }
        val report = (attempt as? ComponentConfigRepository.ImportAttempt.Success)?.value
        if (!valid(report, entries.size)) {
            org.slf4j.LoggerFactory.getLogger(javaClass).error("Compose baseline import failed: {}", attempt)
            throw DesignSystemInitializationException(
                DsFailure.Unprocessable(
                    "COMPOSE_SEED_INVALID",
                    "Compose seed is incompatible with its registered Core",
                ),
            )
        }
    }

    private fun valid(report: ComponentConfigImportResult?, expected: Int): Boolean =
        report != null && report.created == expected && listOf(
            report.rejected, report.unresolvedTokens, report.unresolvedComponentStyles,
            report.unknownProperties, report.unknownStates, report.typeMismatches,
        ).all { it.isEmpty() }

    private fun missingCore(): Nothing = throw DesignSystemInitializationException(
        DsFailure.Conflict(
            code = "COMPOSE_SEED_CORE_UNAVAILABLE",
            message = "Register the exact Compose Core required by the bundled seed",
        ),
    )
}
