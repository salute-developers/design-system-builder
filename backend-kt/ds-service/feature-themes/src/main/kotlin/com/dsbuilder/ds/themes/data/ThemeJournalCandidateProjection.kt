package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.application.DraftChangePolicy
import com.dsbuilder.ds.core.application.JournalCandidateExclusionPolicy
import com.dsbuilder.ds.core.application.JournalCandidateProjection
import com.dsbuilder.ds.core.application.JournalProjectionScope
import com.dsbuilder.ds.core.application.JournalSummaryChange
import com.dsbuilder.ds.core.data.BatchJdbc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Отбрасывает только доказанно неизменённые технические создания новой темы, без сборки JSON-снимков. */
class ThemeJournalCandidateProjection : JournalCandidateProjection {
    override val entityType = "token-value"
    override val requiredChangedTypes = setOf("tenant")

    override fun supports(policies: List<DraftChangePolicy>): Boolean =
        policies.isNotEmpty() && policies.all {
            it is JournalCandidateExclusionPolicy && it.permits(THEME_CREATION_EXCLUSION)
        }

    override fun supportsSummary(policies: List<DraftChangePolicy>): Boolean =
        policies.isNotEmpty() && policies.all { it is ThemeDraftChangePolicy }

    override fun visit(scope: JournalProjectionScope, consume: (List<UUID>) -> Unit) {
        BatchJdbc().visit(
            sql,
            listOf(
                scope.designSystemId,
                scope.boundaryId,
                scope.sequenceNumber,
                scope.previousSequenceNumber,
                scope.tenantId,
                null,
            ),
            decode = { it.getObject("id", UUID::class.java) },
            consume = consume,
        )
    }

    override fun changedValueTokenIds(scope: JournalProjectionScope): Set<UUID> {
        prepareProjectionRead()
        return BatchJdbc().read(
            tokenIdsSql,
            scope.designSystemId,
            scope.boundaryId,
            scope.sequenceNumber,
            scope.previousSequenceNumber,
            scope.tenantId,
        ) { it.getObject("token_id", UUID::class.java) }.toSet()
    }

    override fun visitSummary(scope: JournalProjectionScope, consume: (List<JournalSummaryChange>) -> Unit): Boolean {
        val jdbc = BatchJdbc()
        prepareProjectionRead()
        jdbc.visit(
            summarySql,
            listOf(scope.designSystemId, scope.boundaryId, scope.sequenceNumber, scope.previousSequenceNumber),
            decode = {
                fun snapshot(column: String) = it.getString(column)?.let { Json.parseToJsonElement(it) as JsonObject }
                JournalSummaryChange(
                    it.getString("token_type"),
                    it.getObject("action_id", UUID::class.java),
                    snapshot("before_value"),
                    snapshot("after_value"),
                    Math.toIntExact(it.getLong("amount")),
                    it.getBoolean("tracked"),
                )
            },
            consume = consume,
        )
        return true
    }

    override fun page(
        scope: JournalProjectionScope,
        actionId: UUID,
        tokenType: String?,
        afterId: UUID?,
        limit: Int,
    ): List<UUID> {
        require(limit in 1..500)
        return BatchJdbc().read(
            groupSql,
            scope.designSystemId, scope.boundaryId, scope.sequenceNumber, scope.previousSequenceNumber,
            scope.tenantId, afterId, actionId, tokenType, limit,
        ) { it.getObject("id", UUID::class.java) }
    }

    private fun prepareProjectionRead() {
        // Settings are transaction-local: PostgreSQL restores them on COMMIT or ROLLBACK.
        // A generic cached plan loses selectivity for owner and revision bounds of large journals.
        BatchJdbc().query(
            "SELECT set_config('work_mem', CASE WHEN pg_size_bytes(current_setting('work_mem'))<16777216 " +
                "THEN '16MB' ELSE current_setting('work_mem') END,true), " +
                "set_config('plan_cache_mode','force_custom_plan',true)",
        )
    }

    private val sql = requireNotNull(javaClass.getResource("/dsbuilder/ds/seeds/journal-candidates.sql")).readText()
    private val summarySql = requireNotNull(
        javaClass.getResource("/dsbuilder/ds/seeds/journal-summary.sql"),
    ).readText()
    private val tokenIdsSql = requireNotNull(
        javaClass.getResource("/dsbuilder/ds/seeds/journal-token-ids.sql"),
    ).readText()
    private val groupSql = requireNotNull(
        javaClass.getResource("/dsbuilder/ds/seeds/journal-group-candidates.sql"),
    ).readText()
}

internal const val THEME_CREATION_EXCLUSION = "theme-creation-baseline-v1"
