@file:Suppress("TrailingCommaOnCallSite")

package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.EditorRuleViolationException
import com.dsbuilder.ds.components.application.PropertyValueRepository
import com.dsbuilder.ds.components.domain.InvariantPropertyValue
import com.dsbuilder.ds.components.domain.VariationPropertyValue
import com.dsbuilder.ds.core.application.TokenReferenceCleaner
import com.dsbuilder.ds.core.data.SubjectMutationPaths
import com.dsbuilder.ds.core.data.lockDraftSubjects
import com.dsbuilder.ds.core.domain.ProjectId
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insertReturning
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Exposed persistence for variation and invariant property values. */
@Suppress("TooManyFunctions")
class ExposedPropertyValueRepository : PropertyValueRepository, TokenReferenceCleaner {
    override suspend fun clear(designSystemId: UUID, tokenIds: Set<UUID>) {
        if (tokenIds.isEmpty()) return
        // Редакция удаляемого токена не является базовой редакцией зависимого свойства.
        SubjectMutationPaths.withoutBaseComparison {
            clearInvariantReferences(designSystemId, tokenIds)
            clearStyleCombinationReferences(designSystemId, tokenIds)
            clearVariationReferences(designSystemId, tokenIds)
        }
    }

    private fun clearStyleCombinationReferences(designSystemId: UUID, tokenIds: Set<UUID>) {
        val ids = StyleCombinationsTable.selectAll().where {
            (StyleCombinationsTable.designSystemId eq designSystemId) and
                (StyleCombinationsTable.tokenId inList tokenIds)
        }.map { it[StyleCombinationsTable.id] }.sorted()
        if (ids.isEmpty()) return
        check(lockDraftSubjects(designSystemId, "style-combination", ids))
        ids.chunked(250).forEach { batch ->
            val rows = StyleCombinationsTable.selectAll().where {
                (StyleCombinationsTable.id inList batch) and
                    (StyleCombinationsTable.designSystemId eq designSystemId) and
                    (StyleCombinationsTable.tokenId inList tokenIds)
            }.map { it[StyleCombinationsTable.id] to it }.sortedBy { it.first }
            StyleCombinationRevisionsTable.detachTokenReferences(
                StyleCombinationRevisionsTable.entityId,
                designSystemId,
                rows,
                changedPaths = setOf("/token_id"),
            ) { statement, current ->
                statement[tokenId] = null
                statement[combinationKey] = current[StyleCombinationsTable.combinationKey]
                statement[value] = current[StyleCombinationsTable.value]
                statement[alpha] = current[StyleCombinationsTable.alpha]
                statement[adjustment] = current[StyleCombinationsTable.adjustment]
                statement[position] = current[StyleCombinationsTable.position]
                statement[stateSetId] = current[StyleCombinationsTable.stateSetId]
            }
        }
    }

    private fun clearVariationReferences(designSystemId: UUID, tokenIds: Set<UUID>) {
        val ids =
            VariationPropertyValuesTable.selectAll().where {
                (VariationPropertyValuesTable.designSystemId eq designSystemId) and
                    (VariationPropertyValuesTable.tokenId inList tokenIds)
            }.map { it[VariationPropertyValuesTable.id] }.sorted()
        if (ids.isEmpty()) return
        check(lockDraftSubjects(designSystemId, "variation-property-value", ids))
        // После блокировки читаем заново: параллельное редактирование могло уже сменить ссылку или параметры.
        ids.chunked(250).forEach { batch ->
            val rows = VariationPropertyValuesTable.selectAll().where {
                (VariationPropertyValuesTable.id inList batch) and
                    (VariationPropertyValuesTable.designSystemId eq designSystemId) and
                    (VariationPropertyValuesTable.tokenId inList tokenIds)
            }.map { it[VariationPropertyValuesTable.id] to it }.sortedBy { it.first }
            VariationPropertyValueRevisionsTable.detachTokenReferences(
                VariationPropertyValueRevisionsTable.entityId,
                designSystemId,
                rows,
            ) { statement, current ->
                statement[tokenId] = null
                statement[value] = null
                statement[alpha] = current[VariationPropertyValuesTable.alpha]
                statement[adjustment] = current[VariationPropertyValuesTable.adjustment]
                statement[position] = current[VariationPropertyValuesTable.position]
                statement[stateSetId] = current[VariationPropertyValuesTable.stateSetId]
            }
        }
    }

    private fun clearInvariantReferences(designSystemId: UUID, tokenIds: Set<UUID>) {
        val ids =
            InvariantPropertyValuesTable.selectAll().where {
                (InvariantPropertyValuesTable.designSystemId eq designSystemId) and
                    (InvariantPropertyValuesTable.tokenId inList tokenIds)
            }.map { it[InvariantPropertyValuesTable.id] }.sorted()
        if (ids.isEmpty()) return
        check(lockDraftSubjects(designSystemId, "invariant-property-value", ids))
        ids.chunked(250).forEach { batch ->
            val rows = InvariantPropertyValuesTable.selectAll().where {
                (InvariantPropertyValuesTable.id inList batch) and
                    (InvariantPropertyValuesTable.designSystemId eq designSystemId) and
                    (InvariantPropertyValuesTable.tokenId inList tokenIds)
            }.map { it[InvariantPropertyValuesTable.id] to it }.sortedBy { it.first }
            InvariantPropertyValueRevisionsTable.detachTokenReferences(
                InvariantPropertyValueRevisionsTable.entityId,
                designSystemId,
                rows,
            ) { statement, current ->
                statement[tokenId] = null
                statement[value] = null
                statement[alpha] = current[InvariantPropertyValuesTable.alpha]
                statement[adjustment] = current[InvariantPropertyValuesTable.adjustment]
                statement[position] = current[InvariantPropertyValuesTable.position]
                statement[stateSetId] = current[InvariantPropertyValuesTable.stateSetId]
            }
        }
    }

    override suspend fun listVariation(projectId: ProjectId, systemAdmin: Boolean): List<VariationPropertyValue> =
        VariationPropertyValuesTable.selectAll().where {
            readableVariationValue(projectId, systemAdmin)
        }.map(::variationPropertyValue)

    override suspend fun findVariation(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
    ): VariationPropertyValue? = VariationPropertyValuesTable.selectAll().where {
        (VariationPropertyValuesTable.id eq id) and readableVariationValue(projectId, systemAdmin)
    }.singleOrNull()?.let(::variationPropertyValue)

    override suspend fun listVariationByStyle(
        projectId: ProjectId,
        systemAdmin: Boolean,
        styleId: UUID,
    ): List<VariationPropertyValue>? {
        if (!ComponentOwnership.canReadStyle(projectId, systemAdmin, styleId)) return null
        return VariationPropertyValuesTable.selectAll().where {
            (VariationPropertyValuesTable.styleId eq styleId) and readableVariationValue(projectId, systemAdmin)
        }.map(::variationPropertyValue)
    }

    override suspend fun listVariationByAppearance(
        projectId: ProjectId,
        systemAdmin: Boolean,
        appearanceId: UUID,
    ): List<VariationPropertyValue>? {
        if (!ComponentOwnership.canReadAppearance(projectId, systemAdmin, appearanceId)) return null
        return VariationPropertyValuesTable.selectAll()
            .where {
                (VariationPropertyValuesTable.appearanceId eq appearanceId) and
                    readableVariationValue(projectId, systemAdmin)
            }.map(::variationPropertyValue)
    }

    override suspend fun createVariation(
        projectId: ProjectId,
        systemAdmin: Boolean,
        command: PropertyValueRepository.VariationCreate,
    ): VariationPropertyValue? {
        if (!canWriteVariationReferences(projectId, systemAdmin, command)) return null
        // Значение `enum` проверяется раньше типа: отказ называет допустимые значения выбранного Core.
        EnumValueGuard.check(
            command.propertyId,
            stored(command.tokenId, command.value, command.alpha, command.adjustment, command.stateSetId),
        )
        PropertyStateSetGuard.requireAllowedSet(command.propertyId, command.stateSetId)
        validateCoreAssignment(
            command.propertyId,
            command.appearanceId,
            command.tokenId,
            command.value,
            command.stateSetId,
        )
        val appearance = appearanceRow(command.appearanceId) ?: return null
        IconValueGuard.check(command.propertyId, command.tokenId, command.value, null)
        val designSystemId = appearance[ComponentAppearancesTable.designSystemId]
        val id = StableVariationPropertyValuesTable.insertReturning {
            it[propertyId] = command.propertyId
            it[styleId] = command.styleId
            it[appearanceId] = command.appearanceId
            it[StableVariationPropertyValuesTable.designSystemId] = designSystemId
        }.single()[StableVariationPropertyValuesTable.id]
        VariationPropertyValueRevisionsTable.replaceRevision(
            VariationPropertyValueRevisionsTable.entityId,
            id,
            designSystemId,
        ) {
            it[tokenId] = command.tokenId
            it[value] = command.value.takeIf { command.tokenId == null }
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[position] = 0
            it[stateSetId] = command.stateSetId
        }
        return VariationPropertyValuesTable.selectAll().where { VariationPropertyValuesTable.id eq id }
            .single().let(::variationPropertyValue)
    }

    @Suppress("ReturnCount")
    override suspend fun updateVariation(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
        command: PropertyValueRepository.ValueUpdate,
    ): VariationPropertyValue? {
        if (!canReadValueReferences(projectId, systemAdmin, command.tokenId, command.stateSetId)) return null
        if (!lockComponentSubject(
                StableVariationPropertyValuesTable,
                StableVariationPropertyValuesTable.id,
                StableVariationPropertyValuesTable.designSystemId,
                "variation-property-value",
                id,
            )
        ) {
            return null
        }
        val current = VariationPropertyValuesTable.selectAll().where {
            (VariationPropertyValuesTable.id eq id) and writableVariationValue(projectId, systemAdmin)
        }.singleOrNull() ?: return null
        requireContent(
            command,
            current[VariationPropertyValuesTable.tokenId],
            current[VariationPropertyValuesTable.value],
        )
        IconValueGuard.check(
            current[VariationPropertyValuesTable.propertyId],
            command.tokenId,
            command.value,
            current[VariationPropertyValuesTable.value],
            command.valuePresent,
        )
        EnumValueGuard.check(
            current[VariationPropertyValuesTable.propertyId],
            next(
                command,
                current[VariationPropertyValuesTable.tokenId],
                current[VariationPropertyValuesTable.value],
                current[VariationPropertyValuesTable.alpha],
                current[VariationPropertyValuesTable.adjustment],
                current[VariationPropertyValuesTable.stateSetId],
            ),
        )
        PropertyStateSetGuard.requireAllowedSet(
            current[VariationPropertyValuesTable.propertyId],
            command.stateSetId ?: current[VariationPropertyValuesTable.stateSetId],
        )
        writeVariationRevision(current, command, deleted = false)
        // У литерала `enum` поправок нет: запись снимает и платформенные поправки, сохранённые при прежнем типе.
        if (EnumValueGuard.isEnum(current[VariationPropertyValuesTable.propertyId])) {
            EditorWrites.removeVariationAdjustments(current[VariationPropertyValuesTable.designSystemId], id)
        }
        return VariationPropertyValuesTable.selectAll().where { VariationPropertyValuesTable.id eq id }
            .singleOrNull()?.let(::variationPropertyValue)
    }

    override suspend fun deleteVariation(projectId: ProjectId, systemAdmin: Boolean, id: UUID): Boolean {
        if (!lockComponentSubject(
                StableVariationPropertyValuesTable,
                StableVariationPropertyValuesTable.id,
                StableVariationPropertyValuesTable.designSystemId,
                "variation-property-value",
                id,
            )
        ) {
            return false
        }
        val current = VariationPropertyValuesTable.selectAll().where {
            (VariationPropertyValuesTable.id eq id) and writableVariationValue(projectId, systemAdmin)
        }.singleOrNull() ?: return false
        StyleReferenceWriter.existing(StyleReferenceWriter.Source.Variation(id))?.let {
            StyleReferenceWriter.removeWithStyles(current[VariationPropertyValuesTable.designSystemId], it)
        }
        writeVariationRevision(current, null, deleted = true)
        return true
    }

    override suspend fun listInvariant(projectId: ProjectId, systemAdmin: Boolean): List<InvariantPropertyValue> =
        InvariantPropertyValuesTable.selectAll().where {
            readableInvariantValue(projectId, systemAdmin)
        }.map(::invariantPropertyValue)

    override suspend fun findInvariant(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
    ): InvariantPropertyValue? = InvariantPropertyValuesTable.selectAll().where {
        (InvariantPropertyValuesTable.id eq id) and readableInvariantValue(projectId, systemAdmin)
    }.singleOrNull()?.let(::invariantPropertyValue)

    override suspend fun listInvariantByComponentAndDesignSystem(
        projectId: ProjectId,
        systemAdmin: Boolean,
        componentId: UUID,
        designSystemId: UUID,
    ): List<InvariantPropertyValue>? {
        return InvariantPropertyValuesTable.selectAll().where {
            (InvariantPropertyValuesTable.componentId eq componentId) and
                (InvariantPropertyValuesTable.designSystemId eq designSystemId) and
                readableInvariantValue(projectId, systemAdmin)
        }.map(::invariantPropertyValue)
    }

    override suspend fun createInvariant(
        projectId: ProjectId,
        systemAdmin: Boolean,
        command: PropertyValueRepository.InvariantCreate,
    ): InvariantPropertyValue? {
        if (!canWriteInvariantReferences(projectId, systemAdmin, command)) return null
        EnumValueGuard.check(
            command.propertyId,
            stored(command.tokenId, command.value, command.alpha, command.adjustment, command.stateSetId),
        )
        PropertyStateSetGuard.requireAllowedSet(command.propertyId, command.stateSetId)
        validateCoreAssignment(
            command.propertyId,
            command.appearanceId,
            command.tokenId,
            command.value,
            command.stateSetId,
        )
        IconValueGuard.check(command.propertyId, command.tokenId, command.value, null)
        val id = StableInvariantPropertyValuesTable.insertReturning {
            it[propertyId] = command.propertyId
            it[designSystemId] = command.designSystemId
            it[componentId] = command.componentId
            it[appearanceId] = command.appearanceId
        }.single()[StableInvariantPropertyValuesTable.id]
        InvariantPropertyValueRevisionsTable.replaceRevision(
            InvariantPropertyValueRevisionsTable.entityId,
            id,
            command.designSystemId,
        ) {
            it[tokenId] = command.tokenId
            it[value] = command.value.takeIf { command.tokenId == null }
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[position] = 0
            it[stateSetId] = command.stateSetId
        }
        return InvariantPropertyValuesTable.selectAll().where { InvariantPropertyValuesTable.id eq id }
            .single().let(::invariantPropertyValue)
    }

    @Suppress("ReturnCount")
    override suspend fun updateInvariant(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
        command: PropertyValueRepository.ValueUpdate,
    ): InvariantPropertyValue? {
        if (!canReadValueReferences(projectId, systemAdmin, command.tokenId, command.stateSetId)) return null
        if (!lockComponentSubject(
                StableInvariantPropertyValuesTable,
                StableInvariantPropertyValuesTable.id,
                StableInvariantPropertyValuesTable.designSystemId,
                "invariant-property-value",
                id,
            )
        ) {
            return null
        }
        val current = InvariantPropertyValuesTable.selectAll().where {
            (InvariantPropertyValuesTable.id eq id) and writableInvariantValue(projectId, systemAdmin)
        }.singleOrNull() ?: return null
        requireContent(
            command,
            current[InvariantPropertyValuesTable.tokenId],
            current[InvariantPropertyValuesTable.value],
        )
        IconValueGuard.check(
            current[InvariantPropertyValuesTable.propertyId],
            command.tokenId,
            command.value,
            current[InvariantPropertyValuesTable.value],
            command.valuePresent,
        )
        EnumValueGuard.check(
            current[InvariantPropertyValuesTable.propertyId],
            next(
                command,
                current[InvariantPropertyValuesTable.tokenId],
                current[InvariantPropertyValuesTable.value],
                current[InvariantPropertyValuesTable.alpha],
                current[InvariantPropertyValuesTable.adjustment],
                current[InvariantPropertyValuesTable.stateSetId],
            ),
        )
        PropertyStateSetGuard.requireAllowedSet(
            current[InvariantPropertyValuesTable.propertyId],
            command.stateSetId ?: current[InvariantPropertyValuesTable.stateSetId],
        )
        writeInvariantRevision(current, command, deleted = false)
        // У литерала `enum` поправок нет: запись снимает и платформенные поправки, сохранённые при прежнем типе.
        if (EnumValueGuard.isEnum(current[InvariantPropertyValuesTable.propertyId])) {
            EditorWrites.removeInvariantAdjustments(current[InvariantPropertyValuesTable.designSystemId], id)
        }
        return InvariantPropertyValuesTable.selectAll().where { InvariantPropertyValuesTable.id eq id }
            .singleOrNull()?.let(::invariantPropertyValue)
    }

    override suspend fun deleteInvariant(projectId: ProjectId, systemAdmin: Boolean, id: UUID): Boolean {
        if (!lockComponentSubject(
                StableInvariantPropertyValuesTable,
                StableInvariantPropertyValuesTable.id,
                StableInvariantPropertyValuesTable.designSystemId,
                "invariant-property-value",
                id,
            )
        ) {
            return false
        }
        val current = InvariantPropertyValuesTable.selectAll().where {
            (InvariantPropertyValuesTable.id eq id) and writableInvariantValue(projectId, systemAdmin)
        }.singleOrNull() ?: return false
        StyleReferenceWriter.existing(StyleReferenceWriter.Source.Invariant(id))?.let {
            StyleReferenceWriter.removeWithStyles(current[InvariantPropertyValuesTable.designSystemId], it)
        }
        writeInvariantRevision(current, null, deleted = true)
        return true
    }

    private fun PropertyValueRepository.ValueUpdate.changedPaths(): Set<String> = buildSet {
        if (tokenIdPresent) add("/token_id")
        if (valuePresent) add("/value")
        if (alphaPresent) add("/alpha")
        if (adjustmentPresent) add("/adjustment")
        if (stateSetId != null) add("/state_set_id")
    }

    /** Значение после записи [command] поверх сохранённых полей: его проверяют правила `enum`. */
    @Suppress("LongParameterList")
    private fun next(
        command: PropertyValueRepository.ValueUpdate,
        tokenId: UUID?,
        value: String?,
        alpha: String?,
        adjustment: String?,
        stateSetId: UUID,
    ) = stored(
        if (command.tokenIdPresent) command.tokenId else tokenId,
        if (command.valuePresent) command.value else value,
        if (command.alphaPresent) command.alpha else alpha,
        if (command.adjustmentPresent) command.adjustment else adjustment,
        command.stateSetId ?: stateSetId,
    )

    private fun stored(tokenId: UUID?, value: String?, alpha: String?, adjustment: String?, stateSetId: UUID) =
        EnumValueGuard.stored(tokenId, value, alpha, adjustment, stateSetId)

    /** Изменение не может оставить значение свойства без токена и без литерала: такую запись нечем показать. */
    private fun requireContent(command: PropertyValueRepository.ValueUpdate, tokenId: UUID?, value: String?) {
        val nextToken = if (command.tokenIdPresent) command.tokenId else tokenId
        val nextValue = if (command.valuePresent) command.value else value
        if (nextToken == null && nextValue == null) {
            throw EditorRuleViolationException(
                "property_value_empty",
                "A property value must keep a token or a value; delete it instead",
            )
        }
    }

    private fun writeVariationRevision(
        current: ResultRow,
        command: PropertyValueRepository.ValueUpdate?,
        deleted: Boolean,
    ) {
        val next = PatchedPropertyValue(
            current[VariationPropertyValuesTable.tokenId],
            current[VariationPropertyValuesTable.value],
            current[VariationPropertyValuesTable.alpha],
            current[VariationPropertyValuesTable.adjustment],
            current[VariationPropertyValuesTable.stateSetId],
        ).apply(command)
        if (!deleted && command != null) {
            validateCoreAssignment(
                current[VariationPropertyValuesTable.propertyId],
                current[VariationPropertyValuesTable.appearanceId],
                next.tokenId,
                next.literal,
                next.stateSetId,
                StyleReferenceWriter.Source.Variation(current[VariationPropertyValuesTable.id]),
            )
        }
        val designSystemId = current[VariationPropertyValuesTable.designSystemId]
        val changedPaths = command?.changedPaths()
        if (!deleted && changedPaths?.isEmpty() == true) return
        VariationPropertyValueRevisionsTable.replaceRevision(
            VariationPropertyValueRevisionsTable.entityId,
            current[VariationPropertyValuesTable.id],
            designSystemId,
            deleted,
            changedPaths,
        ) {
            it[tokenId] = next.tokenId
            it[value] = next.storedLiteral
            it[alpha] = next.alpha
            it[adjustment] = next.adjustment
            it[position] = current[VariationPropertyValuesTable.position]
            it[stateSetId] = next.stateSetId
        }
    }

    private fun writeInvariantRevision(
        current: ResultRow,
        command: PropertyValueRepository.ValueUpdate?,
        deleted: Boolean,
    ) {
        val next = PatchedPropertyValue(
            current[InvariantPropertyValuesTable.tokenId],
            current[InvariantPropertyValuesTable.value],
            current[InvariantPropertyValuesTable.alpha],
            current[InvariantPropertyValuesTable.adjustment],
            current[InvariantPropertyValuesTable.stateSetId],
        ).apply(command)
        if (!deleted && command != null) {
            validateCoreAssignment(
                current[InvariantPropertyValuesTable.propertyId],
                current[InvariantPropertyValuesTable.appearanceId],
                next.tokenId,
                next.literal,
                next.stateSetId,
                StyleReferenceWriter.Source.Invariant(current[InvariantPropertyValuesTable.id]),
            )
        }
        val designSystemId = current[InvariantPropertyValuesTable.designSystemId]
        val changedPaths = command?.changedPaths()
        if (!deleted && changedPaths?.isEmpty() == true) return
        InvariantPropertyValueRevisionsTable.replaceRevision(
            InvariantPropertyValueRevisionsTable.entityId,
            current[InvariantPropertyValuesTable.id],
            designSystemId,
            deleted,
            changedPaths,
        ) {
            it[tokenId] = next.tokenId
            it[value] = next.storedLiteral
            it[alpha] = next.alpha
            it[adjustment] = next.adjustment
            it[position] = current[InvariantPropertyValuesTable.position]
            it[stateSetId] = next.stateSetId
        }
    }
}

private fun variationPropertyValue(row: ResultRow) = VariationPropertyValue(
    row[VariationPropertyValuesTable.id], row[VariationPropertyValuesTable.propertyId],
    row[VariationPropertyValuesTable.styleId], row[VariationPropertyValuesTable.appearanceId],
    row[VariationPropertyValuesTable.tokenId], row[VariationPropertyValuesTable.value],
    row[VariationPropertyValuesTable.alpha], row[VariationPropertyValuesTable.adjustment],
    row[VariationPropertyValuesTable.position], row[VariationPropertyValuesTable.stateSetId],
    row[VariationPropertyValuesTable.createdAt], row[VariationPropertyValuesTable.updatedAt],
)

private fun invariantPropertyValue(row: ResultRow) = InvariantPropertyValue(
    row[InvariantPropertyValuesTable.id], row[InvariantPropertyValuesTable.propertyId],
    row[InvariantPropertyValuesTable.designSystemId], row[InvariantPropertyValuesTable.componentId],
    row[InvariantPropertyValuesTable.appearanceId], row[InvariantPropertyValuesTable.tokenId],
    row[InvariantPropertyValuesTable.value], row[InvariantPropertyValuesTable.alpha],
    row[InvariantPropertyValuesTable.adjustment], row[InvariantPropertyValuesTable.position],
    row[InvariantPropertyValuesTable.stateSetId], row[InvariantPropertyValuesTable.createdAt],
    row[InvariantPropertyValuesTable.updatedAt],
)

private fun readableVariationValue(projectId: ProjectId, systemAdmin: Boolean) =
    ComponentOwnership.readableStyle(VariationPropertyValuesTable.styleId, projectId, systemAdmin) and
        ComponentOwnership.readableAppearance(VariationPropertyValuesTable.appearanceId, projectId, systemAdmin)

private fun writableVariationValue(projectId: ProjectId, systemAdmin: Boolean) =
    ComponentOwnership.writableProperty(VariationPropertyValuesTable.propertyId, projectId, systemAdmin) and
        ComponentOwnership.writableStyle(VariationPropertyValuesTable.styleId, projectId, systemAdmin) and
        ComponentOwnership.writableAppearance(VariationPropertyValuesTable.appearanceId, projectId, systemAdmin)

private fun canWriteVariationReferences(
    projectId: ProjectId,
    systemAdmin: Boolean,
    command: PropertyValueRepository.VariationCreate,
): Boolean = ComponentOwnership.canWriteProperty(projectId, systemAdmin, command.propertyId) &&
    ComponentOwnership.canWriteStyle(projectId, systemAdmin, command.styleId) &&
    ComponentOwnership.canWriteAppearance(projectId, systemAdmin, command.appearanceId) &&
    canReadValueReferences(projectId, systemAdmin, command.tokenId, command.stateSetId)

private fun readableInvariantValue(projectId: ProjectId, systemAdmin: Boolean) =
    ComponentOwnership.readableDesignSystem(
        InvariantPropertyValuesTable.designSystemId,
        projectId,
        systemAdmin,
    ) and ComponentOwnership.readableComponent(
        InvariantPropertyValuesTable.componentId,
        projectId,
        systemAdmin,
    ) and ComponentOwnership.readableAppearance(
        InvariantPropertyValuesTable.appearanceId,
        projectId,
        systemAdmin,
    )

private fun writableInvariantValue(projectId: ProjectId, systemAdmin: Boolean) =
    ComponentOwnership.writableProperty(InvariantPropertyValuesTable.propertyId, projectId, systemAdmin) and
        ComponentOwnership.writableDesignSystem(
            InvariantPropertyValuesTable.designSystemId,
            projectId,
            systemAdmin,
        ) and ComponentOwnership.writableComponent(
            InvariantPropertyValuesTable.componentId,
            projectId,
            systemAdmin,
        ) and ComponentOwnership.writableAppearance(
            InvariantPropertyValuesTable.appearanceId,
            projectId,
            systemAdmin,
        )

private fun canWriteInvariantReferences(
    projectId: ProjectId,
    systemAdmin: Boolean,
    command: PropertyValueRepository.InvariantCreate,
): Boolean = ComponentOwnership.canWriteProperty(projectId, systemAdmin, command.propertyId) &&
    ComponentOwnership.canWriteDesignSystem(projectId, systemAdmin, command.designSystemId) &&
    command.componentId in ComponentOwnership.writableComponentIds(projectId, systemAdmin) &&
    ComponentOwnership.canWriteAppearance(projectId, systemAdmin, command.appearanceId) &&
    canReadValueReferences(projectId, systemAdmin, command.tokenId, command.stateSetId)

private fun canReadValueReferences(
    projectId: ProjectId,
    systemAdmin: Boolean,
    tokenId: UUID?,
    stateSetId: UUID?,
): Boolean = (tokenId == null || ComponentOwnership.canReadToken(projectId, systemAdmin, tokenId)) &&
    (stateSetId == null || ComponentOwnership.canReadStateSet(projectId, systemAdmin, stateSetId))
