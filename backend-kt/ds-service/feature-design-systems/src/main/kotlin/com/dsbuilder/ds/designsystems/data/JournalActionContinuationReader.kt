package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadQuery
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.domain.JournalValuePresentation
import com.dsbuilder.ds.designsystems.application.JournalActionCursor
import com.dsbuilder.ds.designsystems.application.JournalActionPage
import com.dsbuilder.ds.designsystems.application.journalPageSize
import com.dsbuilder.ds.designsystems.domain.DraftChange
import com.dsbuilder.ds.designsystems.domain.JournalAction
import com.dsbuilder.ds.designsystems.domain.JournalActionCollector
import com.dsbuilder.ds.designsystems.domain.JournalSubjectAddress
import com.dsbuilder.ds.designsystems.domain.journalSource
import kotlinx.serialization.json.JsonPrimitive
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
/** Продолжение списка читает предметные значения только для кандидатов после позиции курсора. */
internal class JournalActionContinuationReader(
    private val scope: JournalActionReadScope,
    private val describe: (List<Pair<String, UUID>>) -> List<DraftChange>,
    private val tokenTypes: (List<UUID>) -> Map<UUID, String?>,
    private val present: (DraftChange, Map<UUID, String?>) -> JournalValuePresentation?,
    private val projected: (UUID, String?, UUID?, Int) -> List<UUID>?,
) {
    @Suppress("ReturnCount") // Неверные лимит и курсор отклоняются до индексного чтения.
    fun read(read: ModelReadQuery, source: String?): DsResult<JournalActionPage> {
        val size = journalPageSize(read, source) ?: return invalid()
        val cursor = when (val result = JournalActionCursor.decode(read.cursor, read.scope, scope.snapshot, source)) {
            is DsResult.Failure -> return result
            is DsResult.Success -> result.value ?: return invalid()
        }
        return if (!validPosition(cursor, source)) {
            invalid()
        } else {
            val selected = following(cursor, source, size)
            val items = selected.take(size)
            val next = items.lastOrNull()?.takeIf { selected.size > size }?.let {
                JournalActionCursor(it.changedAt, it.actionId).encode(read.scope, scope.snapshot, source)
            }
            DsResult.Success(JournalActionPage(items, scope.snapshot, next, null, null))
        }
    }

    private fun validPosition(cursor: JournalActionCursor, source: String?): Boolean =
        action(Candidate(cursor.candidateKey, cursor.changedAt), source).any {
            it.actionId == cursor.actionId && it.changedAt.compareTo(cursor.changedAt) == 0 &&
                (source == null || source in it.sources)
        }

    private fun following(cursor: JournalActionCursor, source: String?, size: Int): List<JournalAction> {
        val selected = mutableListOf<JournalAction>()
        var after = Candidate(cursor.candidateKey, cursor.changedAt)
        var inclusive = JournalSubjectAddress.parse(cursor.actionId) != null
        while (selected.size <= size) {
            val candidates = candidates(after, inclusive, minOf(50, size + 1 - selected.size))
            if (candidates.isEmpty()) break
            val addresses = candidates.mapNotNull { JournalSubjectAddress.parse(it.key) }
            val singles = singleActions(addresses).groupBy {
                JournalSubjectAddress.parse(it.actionId)?.copy(path = null)?.actionId()
            }
            for (candidate in candidates) {
                val actions = singles[candidate.key] ?: if (candidate.key.startsWith("g_")) {
                    groupAction(candidate.key, source)
                } else {
                    emptyList()
                }
                selected += actions.filter {
                    follows(it, cursor) && (source == null || source in it.sources)
                }
                after = candidate
                inclusive = false
                if (selected.size > size) break
            }
        }
        return selected
    }

    private fun follows(action: JournalAction, cursor: JournalActionCursor): Boolean {
        val sameTime = action.changedAt.compareTo(cursor.changedAt) == 0
        return action.changedAt < cursor.changedAt || (sameTime && action.actionId < cursor.actionId)
    }

    private fun action(candidate: Candidate, source: String?): List<JournalAction> {
        val address = JournalSubjectAddress.parse(candidate.key)
        return if (address != null) singleActions(listOf(address)) else groupAction(candidate.key, source)
    }

    private fun singleActions(addresses: List<JournalSubjectAddress>): List<JournalAction> {
        if (addresses.isEmpty()) return emptyList()
        val changes = describe(addresses.map { it.entityType to it.entityId })
        val ids = changes.mapNotNull(::tokenId).distinct()
        val types = tokenTypes(ids)
        val collector = JournalActionCollector()
        changes.forEach { collector.add(it, null, types, present(it, types)) }
        return collector.result()
    }

    private fun groupAction(key: String, source: String?): List<JournalAction> {
        val group = UUID.fromString(key.removePrefix("g_"))
        val kinds = kinds(group)
        if (source != null && kinds.none { journalSource(it.entityType, it.tokenType) == source }) {
            return emptyList()
        }
        val collector = JournalActionCollector()
        for (kind in kinds) {
            firstVisible(group, kind)?.let { change ->
                val id = tokenId(change)
                val types = if (id == null) emptyMap() else mapOf(id to kind.tokenType)
                collector.add(change, group, types)
            }
        }
        return collector.result().map { it.copy(changedAt = kinds.first().changedAt) }
    }

    private fun tokenId(change: DraftChange): UUID? = when (change.entityType) {
        "token" -> change.entityId
        "token-value" -> (
            (change.currentValue ?: change.previousValue)?.get("token_id")
                as? JsonPrimitive
            )?.content?.let(UUID::fromString)
        else -> null
    }

    private fun firstVisible(group: UUID, kind: Kind): DraftChange? {
        var after: UUID? = null
        while (true) {
            val ids = if (kind.entityType == "token-value") {
                projected(group, kind.tokenType, after, 50) ?: keys(group, kind, after)
            } else {
                keys(group, kind, after)
            }
            if (ids.isEmpty()) return null
            describe(ids.map { kind.entityType to it }).firstOrNull()?.let { return it }
            after = ids.last()
        }
    }

    private fun kinds(group: UUID): List<Kind> = BatchJdbc().read(
        "SELECT DISTINCT edits.entity_type, CAST(token.type AS text) AS token_type, actions.changed_at " +
            "FROM entity_edit_states edits $TOKEN_JOIN " +
            "JOIN journal_actions actions ON actions.design_system_version_id=edits.design_system_version_id " +
            "AND actions.action_id=edits.journal_action_id " +
            "WHERE edits.design_system_version_id=? AND edits.journal_action_id=?",
        scope.sequence,
        scope.boundary,
        group,
    ) { Kind(it.getString(1), it.getString(2), it.getTimestamp(3).toInstant()) }

    private fun keys(group: UUID, kind: Kind, after: UUID?): List<UUID> {
        val position = if (after == null) "" else " AND edits.entity_id>?"
        val arguments = mutableListOf<Any?>(scope.sequence, scope.boundary, group, kind.entityType, kind.tokenType)
        if (after != null) arguments.add(after)
        return BatchJdbc().readArguments(
            "SELECT edits.entity_id FROM entity_edit_states edits $TOKEN_JOIN " +
                "WHERE edits.design_system_version_id=? AND edits.journal_action_id=? AND edits.entity_type=? " +
                "AND CAST(token.type AS text) IS NOT DISTINCT FROM ?::text$position " +
                "ORDER BY edits.entity_id LIMIT 50",
            arguments,
        ) { it.getObject(1, UUID::class.java) }
    }

    private fun candidates(after: Candidate, inclusive: Boolean, limit: Int): List<Candidate> {
        val comparison = if (inclusive) "<=" else "<"
        val arguments = listOf(
            scope.boundary,
            Timestamp.from(after.time),
            after.key,
            scope.boundary,
            Timestamp.from(after.time),
            after.key,
        )
        return BatchJdbc().readArguments(
            """
                WITH grouped AS (
                    SELECT journal_action_key AS key, changed_at FROM journal_actions actions
                    WHERE design_system_version_id=?
                      AND (changed_at, journal_action_key) $comparison (?, ?)
                      AND EXISTS (
                          SELECT 1 FROM entity_edit_states edits
                          WHERE edits.design_system_version_id=actions.design_system_version_id
                            AND edits.journal_action_id=actions.action_id
                      )
                    ORDER BY changed_at DESC, journal_action_key DESC LIMIT $limit
                ), singles AS (
                    SELECT journal_subject_key AS key, updated_at AS changed_at FROM entity_edit_states
                    WHERE design_system_version_id=? AND journal_action_id IS NULL AND revision>0
                      AND (updated_at, journal_subject_key) $comparison (?, ?)
                    ORDER BY updated_at DESC, journal_subject_key DESC LIMIT $limit
                )
                SELECT key, changed_at FROM (
                    SELECT * FROM grouped UNION ALL SELECT * FROM singles
                ) candidates ORDER BY changed_at DESC, key DESC LIMIT $limit
            """.trimIndent(),
            arguments,
        ) { Candidate(it.getString(1), it.getTimestamp(2).toInstant()) }
    }

    private fun invalid() = DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))

    private data class Candidate(val key: String, val time: Instant)
    private data class Kind(val entityType: String, val tokenType: String?, val changedAt: Instant)

    private companion object {
        val TOKEN_JOIN = """
            LEFT JOIN token_values value ON edits.entity_type='token-value' AND value.id=edits.entity_id
            LEFT JOIN LATERAL (
                SELECT type FROM token_revisions revision
                WHERE revision.token_id=CASE WHEN edits.entity_type='token' THEN edits.entity_id ELSE value.token_id END
                  AND revision.version_sequence_number<=?
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) token ON true
        """.trimIndent()
    }
}
