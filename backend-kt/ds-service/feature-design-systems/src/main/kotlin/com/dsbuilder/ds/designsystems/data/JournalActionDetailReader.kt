package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.designsystems.application.JournalActionDetails
import com.dsbuilder.ds.designsystems.domain.DraftChange
import com.dsbuilder.ds.designsystems.domain.JournalSubjectAddress
import java.util.Base64
import java.util.UUID

/** Адресное чтение подробностей; индекс ограничивает выборку одним пакетом и позицией курсора. */
internal class JournalActionDetailReader(
    private val boundary: UUID,
    private val snapshot: String,
    private val projected: (UUID, UUID?, Int) -> List<UUID>? = { _, _, _ -> null },
    private val describe: (List<Pair<String, UUID>>) -> List<DraftChange>,
) {
    fun read(
        actionId: String,
        expectedSnapshot: String,
        limit: Int,
        cursor: String?,
    ): DsResult<JournalActionDetails> {
        if (limit !in 1..200) return invalid()
        if (snapshot != expectedSnapshot) return DsResult.Failure(DsFailure.Conflict("JOURNAL_SNAPSHOT_STALE"))
        val address = JournalSubjectAddress.parse(actionId)
        return if (address != null) {
            readSubject(actionId, address, limit, cursor)
        } else {
            readGroup(actionId, limit, cursor)
        }
    }

    private fun readSubject(
        actionId: String,
        address: JournalSubjectAddress,
        limit: Int,
        cursor: String?,
    ): DsResult<JournalActionDetails> {
        val after = cursor?.let { decode(it, actionId) ?: return invalid() }
        val changes = describe(listOf(address.entityType to address.entityId))
            .sortedWith(compareBy<DraftChange> { it.entityType }.thenBy { it.entityId.toString() })
        val position = after?.let { key ->
            changes.indexOfFirst { it.entityType == key.first && it.entityId == key.second }
        }
        if (position != null && (changes.size == 1 || position < 0)) return invalid()
        val remaining = changes.drop(position?.plus(1) ?: 0)
        val items = remaining.take(limit)
        val next = items.lastOrNull()?.takeIf { remaining.size > limit }
            ?.let { encode(actionId, it.entityType to it.entityId) }
        return if (changes.isEmpty()) {
            DsResult.Failure(DsFailure.NotFound)
        } else {
            DsResult.Success(JournalActionDetails(actionId, snapshot, items, null, next))
        }
    }

    @Suppress("ReturnCount") // Форма ID, наличие группы и курсор проверяются до чтения её значений.
    private fun readGroup(actionId: String, limit: Int, cursor: String?): DsResult<JournalActionDetails> {
        val group = runCatching { UUID.fromString(actionId.removePrefix("g_")) }
            .getOrNull()?.takeIf { actionId == "g_$it" } ?: return invalid()
        val revision = BatchJdbc().read(
            "SELECT revision FROM journal_actions WHERE design_system_version_id=? AND action_id=?",
            boundary, group,
        ) { it.getLong(1) }.singleOrNull() ?: return DsResult.Failure(DsFailure.NotFound)
        var after = cursor?.let { decode(it, actionId) ?: return invalid() }
        val visible = mutableListOf<DraftChange>()
        var exhausted = false
        while (visible.size <= limit) {
            val keys = JournalGroupKeys(boundary, projected).read(group, after, limit + 1 - visible.size)
            if (keys.isEmpty()) {
                exhausted = true
                break
            }
            visible += describe(keys)
            after = keys.last()
        }
        if (visible.isEmpty()) return DsResult.Failure(DsFailure.NotFound)
        val items = visible.take(limit)
        val next = if (exhausted || visible.size <= limit) {
            null
        } else {
            val last = items.last()
            encode(actionId, last.entityType to last.entityId)
        }
        return DsResult.Success(JournalActionDetails(actionId, snapshot, items, "$group/$revision", next))
    }

    private fun encode(actionId: String, after: Pair<String, UUID>): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(
            listOf(
                snapshot,
                actionId,
                after.first,
                after.second.toString(),
            ).joinToString("\n").toByteArray(Charsets.UTF_8),
        )

    private fun decode(cursor: String, actionId: String): Pair<String, UUID>? = runCatching {
        require(cursor.length <= 8192 && cursor.matches(Regex("[A-Za-z0-9_-]+")))
        val fields = String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8).split('\n')
        require(fields.size == 4 && fields[0] == snapshot && fields[1] == actionId)
        fields[2] to UUID.fromString(fields[3])
    }.getOrNull()

    private fun invalid() = DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))
}
