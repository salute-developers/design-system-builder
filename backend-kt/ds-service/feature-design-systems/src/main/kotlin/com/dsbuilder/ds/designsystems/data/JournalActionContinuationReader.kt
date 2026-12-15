package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadQuery
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.domain.JournalValuePresentation
import com.dsbuilder.ds.designsystems.application.JournalActionCursor
import com.dsbuilder.ds.designsystems.application.JournalActionPage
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
    private val entityTypes: Set<String>,
    private val describe: (List<Pair<String, UUID>>) -> List<DraftChange>,
    private val tokenTypes: (List<UUID>) -> Map<UUID, String?>,
    private val present: (DraftChange, Map<UUID, String?>) -> JournalValuePresentation?,
    private val projected: (UUID, String?, UUID?, Int) -> List<UUID>?,
) {
    fun read(
        read: ModelReadQuery,
        source: String?,
        cursor: JournalActionCursor?,
        size: Int,
    ): DsResult<JournalActionPage> {
        return if (cursor != null && !validPosition(cursor, source)) {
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

    private fun following(cursor: JournalActionCursor?, source: String?, size: Int): List<JournalAction> {
        val selected = mutableListOf<JournalAction>()
        var after = cursor?.let { Candidate(it.candidateKey, it.changedAt) }
        var inclusive = cursor?.let { JournalSubjectAddress.parse(it.actionId) } != null
        while (selected.size <= size) {
            val candidates = candidates(after, inclusive, minOf(50, size + 1 - selected.size), source)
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
                    (cursor == null || follows(it, cursor)) && (source == null || source in it.sources)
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
            val lifecycle = if (kind.entityType == "token") firstVisible(group, kind, lifecycleOnly = true) else null
            (lifecycle ?: firstVisible(group, kind))?.let { change ->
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

    private fun firstVisible(group: UUID, kind: Kind, lifecycleOnly: Boolean = false): DraftChange? {
        var after: UUID? = null
        while (true) {
            val ids = if (kind.entityType == "token-value") {
                projected(group, kind.tokenType, after, 50) ?: keys(group, kind, after, lifecycleOnly)
            } else {
                keys(group, kind, after, lifecycleOnly)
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

    private fun keys(group: UUID, kind: Kind, after: UUID?, lifecycleOnly: Boolean): List<UUID> {
        val position = if (after == null) "" else " AND edits.entity_id>?"
        val arguments = mutableListOf<Any?>(scope.sequence, scope.boundary, group, kind.entityType, kind.tokenType)
        if (lifecycleOnly) arguments.addAll(listOf(scope.previous, scope.sequence))
        if (after != null) arguments.add(after)
        // Существование определения проверяется по предметным редакциям, не по времени или порядку UUID.
        val lifecycle = if (lifecycleOnly) TOKEN_LIFECYCLE else ""
        return BatchJdbc().readArguments(
            "SELECT edits.entity_id FROM entity_edit_states edits $TOKEN_JOIN " +
                "WHERE edits.design_system_version_id=? AND edits.journal_action_id=? AND edits.entity_type=? " +
                "AND CAST(token.type AS text) IS NOT DISTINCT FROM ?::text $lifecycle$position " +
                "ORDER BY edits.entity_id LIMIT 50",
            arguments,
        ) { it.getObject(1, UUID::class.java) }
    }

    private fun candidates(after: Candidate?, inclusive: Boolean, limit: Int, source: String?): List<Candidate> {
        val comparison = if (inclusive) "<=" else "<"
        val filter = JournalSourceFilter(source, entityTypes)
        val join = if (filter.needsTokenTypes) TOKEN_JOIN else ""
        val position = after?.let { listOf(Timestamp.from(it.time), it.key) }.orEmpty()
        val joins = if (filter.needsTokenTypes) listOf(scope.sequence, scope.sequence) else emptyList()
        val arguments = listOf(scope.boundary) + position + joins + listOf(scope.boundary) + position
        val groupPosition = if (after == null) "" else "AND (changed_at, journal_action_key) $comparison (?, ?)"
        val singlePosition = if (after == null) "" else "AND (updated_at, journal_subject_key) $comparison (?, ?)"
        return BatchJdbc().readArguments(
            CANDIDATE_SQL.replace("@groupPosition@", groupPosition)
                .replace("@singlePosition@", singlePosition)
                .replace("@join@", join)
                .replace("@predicate@", filter.predicate)
                .replace("@limit@", limit.toString()),
            arguments,
        ) { Candidate(it.getString(1), it.getTimestamp(2).toInstant()) }
    }

    private fun invalid() = DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))

    private data class Candidate(val key: String, val time: Instant)
    private data class Kind(val entityType: String, val tokenType: String?, val changedAt: Instant)

    private companion object {
        val CANDIDATE_SQL = requireNotNull(
            JournalActionContinuationReader::class.java.getResource("/dsbuilder/ds/journal/action-candidates.sql"),
        ).readText()

        val TOKEN_LIFECYCLE = """
            AND EXISTS (
                SELECT 1 FROM tokens entity
                LEFT JOIN LATERAL (
                    SELECT deleted FROM token_revisions revision WHERE revision.token_id=entity.id
                      AND revision.version_sequence_number<=?
                    ORDER BY revision.version_sequence_number DESC LIMIT 1
                ) before ON true
                LEFT JOIN LATERAL (
                    SELECT deleted FROM token_revisions revision WHERE revision.token_id=entity.id
                      AND revision.version_sequence_number<=?
                    ORDER BY revision.version_sequence_number DESC LIMIT 1
                ) after ON true
                WHERE entity.id=edits.entity_id
                  AND COALESCE(NOT before.deleted,false) IS DISTINCT FROM COALESCE(NOT after.deleted,false)
            )
        """.trimIndent()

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
