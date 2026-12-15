package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersionId
import org.jetbrains.exposed.v1.core.IColumnType
import org.jetbrains.exposed.v1.core.LongColumnType
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/** Читает границы версий и редакции сущностей для журнала изменений. */
internal object DraftJournalQueries {
    fun boundary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): BoundaryRow? {
        val requested = versionId?.let { "boundary.id = ? AND boundary.status = 'published'" }
            ?: "boundary.status = 'draft'"
        val access = if (systemAdmin) "TRUE" else "system.project_id = ?"
        val args = mutableListOf<Pair<IColumnType<*>, Any?>>(UUIDColumnType() to designSystemId.value)
        versionId?.let { args += UUIDColumnType() to it.value }
        if (!systemAdmin) args += TextColumnType() to projectId.value
        val sql = """
            SELECT boundary.id, boundary.sequence_number, boundary.created_at
            FROM design_system_versions boundary
            JOIN design_systems system ON system.id = boundary.design_system_id
            WHERE boundary.design_system_id = ? AND $requested AND $access
              AND ds_request_matches_design_system(boundary.design_system_id)
              AND boundary.snapshot IS NULL
            LIMIT 1
        """.trimIndent()
        return TransactionManager.current().exec(sql, args) { rows ->
            if (rows.next()) rows.toBoundary() else null
        }
    }

    fun previousSequence(designSystemId: DesignSystemId, before: Long): Long {
        val sql = """
            SELECT COALESCE(
                max(sequence_number) FILTER (WHERE status = 'published'),
                max(sequence_number) FILTER (WHERE status = 'baseline')
            ) AS sequence_number
            FROM design_system_versions
            WHERE design_system_id = ? AND sequence_number < ?
        """.trimIndent()
        return TransactionManager.current().exec(
            sql,
            listOf(UUIDColumnType() to designSystemId.value, LongColumnType() to before),
        ) { rows ->
            check(rows.next())
            rows.getLong("sequence_number")
        } ?: error("Previous version boundary is missing")
    }

    fun editState(versionId: UUID, entityType: String, entityId: UUID): EditRow? {
        val sql = """
            SELECT revision, last_actor_id, updated_at, journal_action_id
            FROM entity_edit_states
            WHERE design_system_version_id = ? AND entity_type = ? AND entity_id = ?
            LIMIT 1
        """.trimIndent()
        return TransactionManager.current().exec(
            sql,
            listOf(
                UUIDColumnType() to versionId,
                TextColumnType() to entityType,
                UUIDColumnType() to entityId,
            ),
        ) { rows ->
            if (rows.next()) {
                EditRow(
                    rows.getLong("revision"),
                    rows.getString("last_actor_id"),
                    rows.instant("updated_at"),
                    rows.getObject("journal_action_id", UUID::class.java),
                )
            } else {
                null
            }
        }
    }

    fun editStates(versionId: UUID, entityIds: List<UUID>): Map<Pair<String, UUID>, EditRow> {
        if (entityIds.isEmpty()) return emptyMap()
        val placeholders = entityIds.joinToString(",") { "?" }
        val sql = """
            SELECT edits.entity_type, edits.entity_id, edits.revision, edits.last_actor_id, edits.updated_at,
                edits.journal_action_id, actions.changed_at AS group_changed_at
            FROM entity_edit_states edits
            LEFT JOIN journal_actions actions ON actions.design_system_version_id=edits.design_system_version_id
                AND actions.action_id=edits.journal_action_id
            WHERE edits.design_system_version_id = ? AND edits.entity_id IN ($placeholders)
        """.trimIndent()
        val arguments = listOf(UUIDColumnType() to versionId) + entityIds.map { UUIDColumnType() to it }
        return TransactionManager.current().exec(sql, arguments) { rows ->
            buildMap {
                while (rows.next()) {
                    put(
                        rows.getString("entity_type") to rows.getObject("entity_id", UUID::class.java),
                        EditRow(
                            rows.getLong("revision"),
                            rows.getString("last_actor_id"),
                            rows.instant("updated_at"),
                            rows.getObject("journal_action_id", UUID::class.java),
                            rows.getTimestamp("group_changed_at")?.toInstant(),
                        ),
                    )
                }
            }
        }.orEmpty()
    }

    private fun ResultSet.toBoundary() = BoundaryRow(
        id = getObject("id", UUID::class.java),
        sequenceNumber = getLong("sequence_number"),
        createdAt = instant("created_at"),
    )

    private fun ResultSet.instant(column: String): Instant = getTimestamp(column).toInstant()

    data class BoundaryRow(val id: UUID, val sequenceNumber: Long, val createdAt: Instant)
    data class EditRow(
        val revision: Long,
        val actorId: String,
        val changedAt: Instant,
        val actionId: UUID? = null,
        val groupChangedAt: Instant? = null,
    )
}
