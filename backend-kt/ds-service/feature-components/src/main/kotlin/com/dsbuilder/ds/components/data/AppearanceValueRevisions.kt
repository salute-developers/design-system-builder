package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.AppearanceEditorRepository
import com.dsbuilder.ds.components.domain.EditorValueKind
import com.dsbuilder.ds.core.data.lockDraftSubjects
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Запись редакций, блокировки и удаление значений свойств оформления. */
internal object AppearanceValueRevisions {
    /** Цель записи: найденная либо созданная строка значения. */
    class Row(val kind: EditorValueKind, val id: UUID)

    fun update(
        designSystemId: UUID,
        row: Row,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ) {
        lockRows(designSystemId, listOf(row))
        when (row.kind) {
            EditorValueKind.INVARIANT -> updateInvariant(designSystemId, row, command, literal)
            EditorValueKind.VARIATION -> updateVariation(designSystemId, row, command, literal)
            EditorValueKind.COMBINATION -> updateCombination(designSystemId, row, command, literal)
        }
    }

    private fun updateInvariant(
        designSystemId: UUID,
        row: Row,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ) {
        val current = InvariantPropertyValuesTable.selectAll()
            .where { InvariantPropertyValuesTable.id eq row.id }.single()
        val paths = changedPaths(
            Stored(
                current[InvariantPropertyValuesTable.tokenId],
                current[InvariantPropertyValuesTable.value],
                current[InvariantPropertyValuesTable.alpha],
                current[InvariantPropertyValuesTable.adjustment],
            ),
            command,
            literal,
        )
        if (paths.isEmpty()) return
        InvariantPropertyValueRevisionsTable.replaceRevision(
            InvariantPropertyValueRevisionsTable.entityId,
            row.id,
            designSystemId,
            changedPaths = paths,
        ) {
            it[tokenId] = command.tokenId
            it[value] = literal
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[position] = current[InvariantPropertyValuesTable.position]
            it[stateSetId] = current[InvariantPropertyValuesTable.stateSetId]
        }
    }

    private fun updateVariation(
        designSystemId: UUID,
        row: Row,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ) {
        val current = VariationPropertyValuesTable.selectAll()
            .where { VariationPropertyValuesTable.id eq row.id }.single()
        val paths = changedPaths(
            Stored(
                current[VariationPropertyValuesTable.tokenId],
                current[VariationPropertyValuesTable.value],
                current[VariationPropertyValuesTable.alpha],
                current[VariationPropertyValuesTable.adjustment],
            ),
            command,
            literal,
        )
        if (paths.isEmpty()) return
        VariationPropertyValueRevisionsTable.replaceRevision(
            VariationPropertyValueRevisionsTable.entityId,
            row.id,
            designSystemId,
            changedPaths = paths,
        ) {
            it[tokenId] = command.tokenId
            it[value] = literal
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[position] = current[VariationPropertyValuesTable.position]
            it[stateSetId] = current[VariationPropertyValuesTable.stateSetId]
        }
    }

    private fun updateCombination(
        designSystemId: UUID,
        row: Row,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ) {
        val current = StyleCombinationsTable.selectAll().where { StyleCombinationsTable.id eq row.id }.single()
        val token = current[StyleCombinationsTable.tokenId]
        val paths = changedPaths(
            Stored(
                token,
                current[StyleCombinationsTable.value].takeIf { token == null },
                current[StyleCombinationsTable.alpha],
                current[StyleCombinationsTable.adjustment],
            ),
            command,
            literal,
        )
        if (paths.isEmpty()) return
        StyleCombinationRevisionsTable.replaceRevision(
            StyleCombinationRevisionsTable.entityId,
            row.id,
            designSystemId,
            changedPaths = paths,
        ) {
            it[combinationKey] = current[StyleCombinationsTable.combinationKey]
            it[value] = literal.orEmpty()
            it[tokenId] = command.tokenId
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[position] = current[StyleCombinationsTable.position]
            it[stateSetId] = current[StyleCombinationsTable.stateSetId]
        }
    }

    /** Сохранённые поля значения, которые операция сравнивает с новыми. */
    private class Stored(val tokenId: UUID?, val value: String?, val alpha: String?, val adjustment: String?)

    private fun changedPaths(
        stored: Stored,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ): Set<String> = buildSet {
        if (stored.tokenId != command.tokenId) add("/token_id")
        if (stored.value != literal) add("/value")
        if (stored.alpha != command.alpha) add("/alpha")
        if (stored.adjustment != command.adjustment) add("/adjustment")
    }

    fun move(designSystemId: UUID, row: Row, position: Int) {
        when (row.kind) {
            EditorValueKind.INVARIANT -> moveInvariant(designSystemId, row, position)
            EditorValueKind.VARIATION -> moveVariation(designSystemId, row, position)
            EditorValueKind.COMBINATION -> moveCombination(designSystemId, row, position)
        }
    }

    private fun moveInvariant(designSystemId: UUID, row: Row, position: Int) {
        val current = InvariantPropertyValuesTable.selectAll()
            .where { InvariantPropertyValuesTable.id eq row.id }.single()
        if (current[InvariantPropertyValuesTable.position] == position) return
        InvariantPropertyValueRevisionsTable.replaceRevision(
            InvariantPropertyValueRevisionsTable.entityId,
            row.id,
            designSystemId,
            changedPaths = setOf("/position"),
        ) {
            it[tokenId] = current[InvariantPropertyValuesTable.tokenId]
            it[value] = current[InvariantPropertyValuesTable.value]
            it[alpha] = current[InvariantPropertyValuesTable.alpha]
            it[adjustment] = current[InvariantPropertyValuesTable.adjustment]
            it[InvariantPropertyValueRevisionsTable.position] = position
            it[stateSetId] = current[InvariantPropertyValuesTable.stateSetId]
        }
    }

    private fun moveVariation(designSystemId: UUID, row: Row, position: Int) {
        val current = VariationPropertyValuesTable.selectAll()
            .where { VariationPropertyValuesTable.id eq row.id }.single()
        if (current[VariationPropertyValuesTable.position] == position) return
        VariationPropertyValueRevisionsTable.replaceRevision(
            VariationPropertyValueRevisionsTable.entityId,
            row.id,
            designSystemId,
            changedPaths = setOf("/position"),
        ) {
            it[tokenId] = current[VariationPropertyValuesTable.tokenId]
            it[value] = current[VariationPropertyValuesTable.value]
            it[alpha] = current[VariationPropertyValuesTable.alpha]
            it[adjustment] = current[VariationPropertyValuesTable.adjustment]
            it[VariationPropertyValueRevisionsTable.position] = position
            it[stateSetId] = current[VariationPropertyValuesTable.stateSetId]
        }
    }

    private fun moveCombination(designSystemId: UUID, row: Row, position: Int) {
        val current = StyleCombinationsTable.selectAll().where { StyleCombinationsTable.id eq row.id }.single()
        if (current[StyleCombinationsTable.position] == position) return
        StyleCombinationRevisionsTable.replaceRevision(
            StyleCombinationRevisionsTable.entityId,
            row.id,
            designSystemId,
            changedPaths = setOf("/position"),
        ) {
            it[combinationKey] = current[StyleCombinationsTable.combinationKey]
            it[value] = current[StyleCombinationsTable.value]
            it[tokenId] = current[StyleCombinationsTable.tokenId]
            it[alpha] = current[StyleCombinationsTable.alpha]
            it[adjustment] = current[StyleCombinationsTable.adjustment]
            it[StyleCombinationRevisionsTable.position] = position
            it[stateSetId] = current[StyleCombinationsTable.stateSetId]
        }
    }

    fun remove(designSystemId: UUID, row: Row) {
        lockRows(designSystemId, listOf(row))
        StyleReferenceWriter.existing(source(row))?.let { StyleReferenceWriter.removeWithStyles(designSystemId, it) }
        when (row.kind) {
            EditorValueKind.INVARIANT -> removeInvariant(designSystemId, row)
            EditorValueKind.VARIATION -> removeVariation(designSystemId, row)
            EditorValueKind.COMBINATION -> removeCombination(designSystemId, row)
        }
    }

    private fun removeInvariant(designSystemId: UUID, row: Row) {
        val adjustments = InvariantPlatformParamAdjustmentsTable.selectAll()
            .where { InvariantPlatformParamAdjustmentsTable.ipvId eq row.id }.toList()
        lock(designSystemId, "invariant-platform-param-adjustment", adjustments) {
            it[InvariantPlatformParamAdjustmentsTable.id]
        }
        adjustments.forEach { EditorWrites.removeInvariantAdjustment(designSystemId, it) }
        EditorWrites.removeInvariantValue(
            designSystemId,
            InvariantPropertyValuesTable.selectAll().where { InvariantPropertyValuesTable.id eq row.id }.single(),
        )
    }

    private fun removeVariation(designSystemId: UUID, row: Row) {
        val adjustments = VariationPlatformParamAdjustmentsTable.selectAll()
            .where { VariationPlatformParamAdjustmentsTable.vpvId eq row.id }.toList()
        lock(designSystemId, "variation-platform-param-adjustment", adjustments) {
            it[VariationPlatformParamAdjustmentsTable.id]
        }
        adjustments.forEach { EditorWrites.removeVariationAdjustment(designSystemId, it) }
        EditorWrites.removeVariationValue(
            designSystemId,
            VariationPropertyValuesTable.selectAll().where { VariationPropertyValuesTable.id eq row.id }.single(),
        )
    }

    private fun removeCombination(designSystemId: UUID, row: Row) {
        val members = StyleCombinationMembersTable.selectAll()
            .where { StyleCombinationMembersTable.combinationId eq row.id }.toList()
        lock(designSystemId, "style-combination-member", members) { it[StyleCombinationMembersTable.id] }
        members.forEach { EditorWrites.removeCombinationMember(designSystemId, it) }
        EditorWrites.removeCombination(
            designSystemId,
            StyleCombinationsTable.selectAll().where { StyleCombinationsTable.id eq row.id }.single(),
        )
    }

    fun lock(designSystemId: UUID, type: String, rows: List<ResultRow>, id: (ResultRow) -> UUID) {
        check(lockDraftSubjects(designSystemId, type, rows.map(id)))
    }

    fun lockRows(designSystemId: UUID, rows: List<Row>) {
        rows.groupBy({ it.kind }, { it.id }).forEach { (kind, ids) ->
            val type = when (kind) {
                EditorValueKind.INVARIANT -> "invariant-property-value"
                EditorValueKind.VARIATION -> "variation-property-value"
                EditorValueKind.COMBINATION -> "style-combination"
            }
            check(lockDraftSubjects(designSystemId, type, ids))
        }
    }

    /** Сохранённое литеральное значение строки; для комбинаций стилей значения иконок не хранятся. */
    fun storedValue(row: Row): String? = when (row.kind) {
        EditorValueKind.INVARIANT -> InvariantPropertyValuesTable.selectAll()
            .where { InvariantPropertyValuesTable.id eq row.id }.singleOrNull()?.get(InvariantPropertyValuesTable.value)
        EditorValueKind.VARIATION -> VariationPropertyValuesTable.selectAll()
            .where { VariationPropertyValuesTable.id eq row.id }.singleOrNull()?.get(VariationPropertyValuesTable.value)
        EditorValueKind.COMBINATION -> null
    }

    fun source(row: Row): StyleReferenceWriter.Source = when (row.kind) {
        EditorValueKind.INVARIANT -> StyleReferenceWriter.Source.Invariant(row.id)
        EditorValueKind.VARIATION -> StyleReferenceWriter.Source.Variation(row.id)
        EditorValueKind.COMBINATION -> StyleReferenceWriter.Source.Combination(row.id)
    }
}
