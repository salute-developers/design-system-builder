package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.data.BatchJdbc
import java.util.UUID

/** Индексный курсор состава; технические значения темы отбрасываются SQL-проекцией до чтения JSON. */
internal class JournalGroupKeys(
    private val boundary: UUID,
    private val projected: (UUID, UUID?, Int) -> List<UUID>?,
) {
    fun read(group: UUID, after: Pair<String, UUID>?, limit: Int): List<Pair<String, UUID>> {
        val result = mutableListOf<Pair<String, UUID>>()
        var type = nextType(group, after?.first, inclusive = true)
        while (type != null && result.size < limit) {
            val position = after?.takeIf { it.first == type }?.second
            val remaining = limit - result.size
            val ids = if (type == "token-value") projected(group, position, remaining) else null
            val selected = ids ?: keys(group, type, position, remaining)
            result += selected.map { type to it }
            type = if (selected.size < remaining) nextType(group, type, inclusive = false) else null
        }
        return result
    }

    private fun nextType(group: UUID, after: String?, inclusive: Boolean): String? {
        val comparison = if (inclusive) ">=" else ">"
        val condition = if (after == null) "" else " AND entity_type $comparison ?"
        val args = mutableListOf<Any?>(boundary, group).also { if (after != null) it.add(after) }
        return BatchJdbc().readArguments(
            "SELECT entity_type FROM entity_edit_states WHERE design_system_version_id=? " +
                "AND journal_action_id=?$condition ORDER BY entity_type, entity_id LIMIT 1",
            args,
        ) { it.getString(1) }.singleOrNull()
    }

    private fun keys(group: UUID, type: String, after: UUID?, limit: Int): List<UUID> {
        val condition = if (after == null) "" else " AND entity_id>?"
        val args = mutableListOf<Any?>(boundary, group, type)
        if (after != null) args.add(after)
        args.add(limit)
        return BatchJdbc().readArguments(
            "SELECT entity_id FROM entity_edit_states WHERE design_system_version_id=? " +
                "AND journal_action_id=? AND entity_type=?$condition ORDER BY entity_id LIMIT ?",
            args,
        ) { it.getObject(1, UUID::class.java) }
    }
}
