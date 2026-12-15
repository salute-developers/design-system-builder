package com.dsbuilder.ds.components.data

import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Участники сочетаний на границе одного импорта. Стиль — единственное значение редакции участника. */
internal class ImportedCombinationMembers(
    private val owner: UUID,
    private val sync: ComponentConfigImportSync,
) {
    private val included = mutableSetOf<Pair<UUID, UUID>>()

    // После включения участника убираем его из кандидатов на удаление.
    private val remaining by lazy {
        val members = StyleCombinationMembersTable
        members.selectAll().where { members.designSystemId eq owner }
            .groupBy { it[members.combinationId] }
            .mapValues { (_, rows) -> rows.associateTo(mutableMapOf()) { it[members.styleId] to it[members.id] } }
    }

    private fun previous(combination: UUID): MutableMap<UUID, UUID>? {
        if (sync.createdDuringImport(combination)) return null
        return remaining[combination]
    }

    fun include(combination: UUID, style: UUID) {
        if (!included.add(combination to style)) return
        if (previous(combination)?.remove(style) != null) return

        val table = StableStyleCombinationMembersTable
        val id = sync.stable(owner, table, table.id, table.createdAt) { statement ->
            statement[combinationId] = combination
            statement[designSystemId] = owner
        }
        sync.write(
            StyleCombinationMemberRevisionsTable,
            StyleCombinationMembersTable,
            StyleCombinationMemberRevisionsTable.entityId,
            id,
            owner,
        ) { statement -> statement[styleId] = style }
    }

    fun removeUnused(combination: UUID) {
        previous(combination)?.values.orEmpty().forEach { id ->
            sync.remove(StyleCombinationMemberRevisionsTable, StyleCombinationMemberRevisionsTable.entityId, id, owner)
        }
    }
}
