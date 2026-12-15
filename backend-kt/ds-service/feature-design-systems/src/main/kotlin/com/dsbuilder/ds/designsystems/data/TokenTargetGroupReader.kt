package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.designsystems.application.DraftTokenTargetPage
import java.util.UUID

/** Проверяет полный актуальный состав только групп, найденных в адресной странице. */
internal class TokenTargetGroupReader(private val scope: TokenTargetScope) {
    fun enrich(page: DraftTokenTargetPage): DraftTokenTargetPage {
        val jdbc = BatchJdbc()
        val groups = jdbc.read(
            """
            WITH selected AS (
              SELECT entity_type,entity_id,journal_action_id FROM entity_edit_states
              WHERE design_system_version_id=? AND journal_action_id IS NOT NULL AND entity_id=ANY(?)
            ), allowed AS (
              SELECT a.action_id,a.revision FROM journal_actions a
              WHERE a.design_system_version_id=? AND a.action_id IN (SELECT journal_action_id FROM selected)
                AND NOT EXISTS (
                  SELECT 1 FROM entity_edit_states s
                  LEFT JOIN token_values v ON s.entity_type='token-value' AND v.id=s.entity_id
                  WHERE s.design_system_version_id=a.design_system_version_id AND s.journal_action_id=a.action_id
                    AND NOT ((s.entity_type='token' AND s.entity_id=ANY(?)) OR
                      (s.entity_type='token-value' AND COALESCE(v.tenant_id=? AND v.token_id=ANY(?),false)))
                )
            )
            SELECT s.entity_type,s.entity_id,s.journal_action_id,a.revision
            FROM selected s LEFT JOIN allowed a ON a.action_id=s.journal_action_id
            """.trimIndent(),
            scope.draftId,
            jdbc.uuids(page.targets.map { it.target.entityId }),
            scope.draftId,
            jdbc.uuids(scope.tokenIds),
            scope.tenantId,
            jdbc.uuids(scope.tokenIds),
        ) {
            val id = it.getObject(3, UUID::class.java)
            val revision = it.getString(4)
            (it.getString(1) to it.getObject(2, UUID::class.java)) to
                ("g_$id" to revision?.let { "$id/$it" })
        }.toMap()
        return page.copy(
            targets = page.targets.map {
                val group = groups[it.target.entityType to it.target.entityId]
                it.copy(actionId = group?.first, actionFingerprint = group?.second)
            },
        )
    }
}
