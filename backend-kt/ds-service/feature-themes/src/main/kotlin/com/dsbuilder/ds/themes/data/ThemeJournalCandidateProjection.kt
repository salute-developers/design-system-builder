package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.application.DraftChangePolicy
import com.dsbuilder.ds.core.application.JournalCandidateExclusionPolicy
import com.dsbuilder.ds.core.application.JournalCandidateProjection
import com.dsbuilder.ds.core.application.JournalProjectionScope
import com.dsbuilder.ds.core.data.BatchJdbc
import java.util.UUID

/** Отбрасывает только доказанно неизменённые технические создания новой темы, без сборки JSON-снимков. */
class ThemeJournalCandidateProjection : JournalCandidateProjection {
    override val entityType = "token-value"
    override val requiredChangedTypes = setOf("tenant")

    override fun supports(policies: List<DraftChangePolicy>): Boolean =
        policies.isNotEmpty() && policies.all {
            it is JournalCandidateExclusionPolicy && it.permits(THEME_CREATION_EXCLUSION)
        }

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

    private val sql = requireNotNull(javaClass.getResource("/dsbuilder/ds/seeds/journal-candidates.sql")).readText()
    private val groupSql = requireNotNull(
        javaClass.getResource("/dsbuilder/ds/seeds/journal-group-candidates.sql"),
    ).readText()
}

internal const val THEME_CREATION_EXCLUSION = "theme-creation-baseline-v1"
