package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.AppearanceEditorRepository
import com.dsbuilder.ds.components.application.EditorRuleViolationException
import com.dsbuilder.ds.components.application.RepairCoreProblem
import com.dsbuilder.ds.components.application.StateRepository
import com.dsbuilder.ds.components.domain.AppearanceEditorModel
import com.dsbuilder.ds.components.domain.CoreValueCompatibility
import com.dsbuilder.ds.components.domain.EditorPropertyValue
import com.dsbuilder.ds.components.domain.EditorValueKind
import com.dsbuilder.ds.components.domain.StoredPropertyValue
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.lockDraftSubjects
import com.dsbuilder.ds.core.domain.ProjectId
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insertReturning
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Операции редактора над значениями свойств оформления: область, набор состояний, токен и вложенная ссылка. */
@Suppress("TooManyFunctions")
internal class AppearanceEditorValueOperations(private val states: StateRepository) {
    /** Цель записи: найденная либо созданная строка значения. */
    private class Row(val kind: EditorValueKind, val id: UUID)

    /** Область значения: свойство, стили, оси стилей и состояния набора. */
    private class Scope(
        val property: ResultRow,
        val styleIds: List<UUID>,
        val axisIds: List<UUID>,
        val stateIds: List<UUID>,
    ) {
        val propertyId: UUID get() = property[PropertiesTable.id]
        val kind: EditorValueKind
            get() = when (styleIds.size) {
                0 -> EditorValueKind.INVARIANT
                1 -> EditorValueKind.VARIATION
                else -> EditorValueKind.COMBINATION
            }
    }

    suspend fun setPropertyValue(
        projectId: ProjectId,
        systemAdmin: Boolean,
        appearanceId: UUID,
        command: AppearanceEditorRepository.PropertyValueSet,
        preservedStateIds: List<UUID>? = null,
    ): EditorPropertyValue? {
        val appearance = EditorSupport.writableAppearance(projectId, systemAdmin, appearanceId) ?: return null
        val designSystemId = appearance[ComponentAppearancesTable.designSystemId]
        val componentId = appearance[ComponentAppearancesTable.componentId]
        val scope = scope(appearanceId, componentId, command.scope, preservedStateIds)
        // Значение `enum` — только литерал из списка: проверка раньше типа, чтобы отказ назвал допустимые значения.
        EnumValueGuard.check(
            scope.property,
            StoredPropertyValue(
                command.value,
                tokenReference = command.tokenId != null,
                alpha = command.alpha,
                adjustment = command.adjustment,
                states = scope.stateIds.isNotEmpty(),
            ),
        )
        PropertyStateSetGuard.requireAllowed(scope.propertyId, scope.stateIds)
        val propertyType = scope.property[PropertiesTable.type].wireValue
        val tokenType = tokenType(projectId, systemAdmin, designSystemId, command.tokenId)
        checkType(propertyType, tokenType ?: command.type ?: propertyType)
        if (command.tokenId == null &&
            !CoreValueCompatibility.literalFits(propertyType, command.value, coreComponentPlatform(componentId))
        ) {
            throw EditorRuleViolationException(
                "incompatible_value_type",
                "The literal does not fit the current Core property",
            )
        }
        val stateSetId = EditorSupport.resolveStateSet(states, scope.stateIds)
        val match = find(appearanceId, scope, stateSetId)
        // Совпадение имён могло найти прежнюю строку с состоянием чужого компонента.
        if (match != null && match.second != stateSetId) {
            PropertyStateSetGuard.requireAllowedSet(scope.propertyId, match.second)
        }
        val existing = match?.first
        IconValueGuard.check(scope.propertyId, command.tokenId, command.value, existing?.let(::storedValue))
        val reference = referenceOf(projectId, systemAdmin, appearance, propertyType, command, existing?.let(::source))
        val literal = (reference?.text ?: command.value).takeIf { command.tokenId == null }
        val row = existing ?: create(designSystemId, componentId, appearanceId, scope, stateSetId, command, literal)
        if (existing != null) {
            update(designSystemId, existing, command, literal)
            // У литерала `enum` поправок нет: запись литерала снимает и платформенные поправки, сохранённые, пока
            // свойство имело другой тип. Иначе запись осталась бы недопустимой, а убрать поправку было бы нечем.
            if (scope.property[PropertiesTable.type] == PropertyTypeDb.ENUM) removeAdjustments(designSystemId, existing)
        }
        linkProperty(scope.propertyId, scope.axisIds)
        StyleReferenceWriter.write(designSystemId, source(row), reference, componentId)
        return AppearanceEditorModelReader.read(projectId, systemAdmin, appearanceId, null)!!
            .propertyValues.first { it.id == row.id }
    }

    suspend fun removePropertyValue(
        projectId: ProjectId,
        systemAdmin: Boolean,
        appearanceId: UUID,
        command: AppearanceEditorRepository.PropertyValueScope,
    ): Boolean {
        val appearance = EditorSupport.writableAppearance(projectId, systemAdmin, appearanceId) ?: return false
        val designSystemId = appearance[ComponentAppearancesTable.designSystemId]
        val componentId = appearance[ComponentAppearancesTable.componentId]
        val scope = scope(appearanceId, componentId, command)
        val stateSetId = EditorSupport.resolveStateSet(states, scope.stateIds)
        val existing = find(appearanceId, scope, stateSetId)?.first ?: return false
        remove(designSystemId, existing)
        return true
    }

    /** Исправляет назначение по устойчивому ID, не требуя наличия исходного свойства в новом Core. */
    @Suppress("ReturnCount") // Independent not-found and optimistic-lock exits precede all writes.
    suspend fun repairValue(projectId: ProjectId, admin: Boolean, command: RepairCoreProblem): DsResult<Unit> {
        val appearance = EditorSupport.writableAppearance(projectId, admin, command.appearanceId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val ds = appearance[ComponentAppearancesTable.designSystemId]
        val source = Row(command.valueKind, command.valueId)
        lockRows(ds, listOf(source))
        val model = AppearanceEditorModelReader.read(projectId, admin, command.appearanceId, null)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val current = model.propertyValues.find { it.id == command.valueId && it.kind == command.valueKind }
            ?: return DsResult.Failure(DsFailure.NotFound)
        if ((current.revision ?: 0L) != command.expectedRevision) {
            return DsResult.Failure(DsFailure.Conflict("CORE_PROBLEM_STALE"))
        }
        if (command.targetPropertyId != null) {
            val result = transferValue(projectId, admin, command, model, current)
            if (result is DsResult.Failure) return result
        }
        remove(ds, source)
        return DsResult.Success(Unit)
    }

    @Suppress("ReturnCount") // Guard clauses guarantee no write before transfer preconditions pass.
    private suspend fun transferValue(
        projectId: ProjectId,
        admin: Boolean,
        command: RepairCoreProblem,
        model: AppearanceEditorModel,
        current: EditorPropertyValue,
    ): DsResult<Unit> {
        val target = requireNotNull(command.targetPropertyId)
        val ds = model.appearance.designSystemId
        val catalog = CoreCompatibilityCatalog(ds, null)
        if (catalog.adjustments[current.id].orEmpty().isNotEmpty()) {
            return DsResult.Failure(DsFailure.Conflict("CORE_TRANSFER_PLATFORM_ADJUSTMENTS"))
        }
        val occupied = model.propertyValues.any {
            it.propertyId == target && it.styleIds.sorted() == current.styleIds.sorted() &&
                it.stateSetId == current.stateSetId
        }
        if (occupied) return DsResult.Failure(DsFailure.Conflict("CORE_TRANSFER_TARGET_OCCUPIED"))
        val stateIds = catalog.sets.getValue(current.stateSetId)
        if (stateIds.any { it !in catalog.states }) {
            return DsResult.Failure(DsFailure.Unprocessable("Transfer failed", "CORE_STATE_REMOVED"))
        }
        val transferred = setPropertyValue(
            projectId, admin, command.appearanceId,
            AppearanceEditorRepository.PropertyValueSet(
                AppearanceEditorRepository.PropertyValueScope(target, current.styleIds, emptyList()), null,
                current.tokenId, current.value, current.alpha, current.adjustment,
                current.reference?.let {
                    AppearanceEditorRepository.StyleReferenceInput(it.targetAppearanceId, it.styleIds)
                },
            ),
            preservedStateIds = stateIds,
        ) ?: return DsResult.Failure(DsFailure.NotFound)
        move(ds, Row(transferred.kind, transferred.id), current.position)
        return DsResult.Success(Unit)
    }

    suspend fun reorderStates(
        projectId: ProjectId,
        systemAdmin: Boolean,
        appearanceId: UUID,
        command: AppearanceEditorRepository.StateOrder,
    ): List<EditorPropertyValue>? {
        val appearance = EditorSupport.writableAppearance(projectId, systemAdmin, appearanceId) ?: return null
        val designSystemId = appearance[ComponentAppearancesTable.designSystemId]
        val componentId = appearance[ComponentAppearancesTable.componentId]
        val scopeCommand = AppearanceEditorRepository.PropertyValueScope(
            command.propertyId,
            command.styleIds,
            emptyList(),
        )
        val scope = scope(appearanceId, componentId, scopeCommand)
        val emptySet = EditorSupport.emptyStateSet(states)
        val rows = rowsOf(appearanceId, scope).filter { it.second != emptySet }
        val wanted = command.states.map { names ->
            EditorSupport.resolveStateSet(states, EditorSupport.stateIds(componentId, names))
        }
        // Наборы сравниваются по именам: строка в «тени» общего состояния и запрос с общим — одно состояние.
        val keys = EditorSupport.stateKeys(rows.map { it.second } + wanted)
        val wantedKeys = wanted.map(keys::getValue)
        val existingKeys = rows.map { keys.getValue(it.second) }
        val sameSets = wantedKeys.toSet() == existingKeys.toSet() && wantedKeys.distinct().size == wantedKeys.size
        if (wanted.size != rows.size || !sameSets) {
            throw EditorRuleViolationException(
                "invalid_order",
                "The order must list every state value of the property once",
            )
        }
        val byState = rows.associate { keys.getValue(it.second) to it.first }
        lockRows(designSystemId, rows.map { it.first })
        wantedKeys.forEachIndexed { index, key -> move(designSystemId, byState.getValue(key), index + 1) }
        val model = AppearanceEditorModelReader.read(projectId, systemAdmin, appearanceId, null)!!
        val styles = scope.styleIds.sorted()
        return model.propertyValues.filter { it.propertyId == command.propertyId && it.styleIds.sorted() == styles }
    }

    // ---- область значения --------------------------------------------------------------------------------------

    private fun scope(
        appearanceId: UUID,
        componentId: UUID,
        command: AppearanceEditorRepository.PropertyValueScope,
        preservedStateIds: List<UUID>? = null,
    ): Scope {
        val property = PropertiesTable.selectAll().where {
            (PropertiesTable.id eq command.propertyId) and (PropertiesTable.componentId eq componentId)
        }.singleOrNull() ?: throw EditorRuleViolationException(
            "property_not_found",
            "The property does not belong to the component",
        )
        val styleIds = command.styleIds.distinct()
        val styleAxes = EditorSupport.styleAxes(appearanceId)
        val axes = styleIds.map { styleAxes[it] }
        if (axes.any { it == null } || axes.distinct().size != axes.size) {
            throw EditorRuleViolationException(
                "invalid_scope",
                "Styles must belong to distinct axes of the configuration",
            )
        }
        val axisIds = axes.filterNotNull()
        val axisVariations = AppearanceVariationsTable.selectAll()
            .where { AppearanceVariationsTable.id inList axisIds }
            .associate { it[AppearanceVariationsTable.id] to it[AppearanceVariationsTable.variationId] }
        return Scope(
            property,
            styleIds,
            axisIds.map { axisVariations.getValue(it) },
            preservedStateIds ?: EditorSupport.stateIds(componentId, command.states),
        )
    }

    // ---- проверки значения -------------------------------------------------------------------------------------

    private fun checkType(slot: String, valueType: String) {
        if (!CoreValueCompatibility.tokenFits(slot, valueType)) {
            throw EditorRuleViolationException(
                "incompatible_value_type",
                "A '$valueType' value does not fit a '$slot' property",
            )
        }
    }

    private fun tokenType(projectId: ProjectId, systemAdmin: Boolean, designSystemId: UUID, tokenId: UUID?): String? {
        if (tokenId == null) return null
        val token = ComponentTokensTable.selectAll().where { ComponentTokensTable.id eq tokenId }.singleOrNull()
        val tokenSystem = token?.get(ComponentTokensTable.designSystemId)
        val foreign = tokenSystem != null && tokenSystem != designSystemId
        val unavailable = token == null || token[ComponentTokensTable.enabled] == false || foreign
        if (unavailable || !ComponentOwnership.canReadToken(projectId, systemAdmin, tokenId)) {
            throw EditorRuleViolationException("token_not_found", "The token is not available in this design system")
        }
        return token[ComponentTokensTable.type]
    }

    private fun referenceOf(
        projectId: ProjectId,
        systemAdmin: Boolean,
        appearance: ResultRow,
        propertyType: String,
        command: AppearanceEditorRepository.PropertyValueSet,
        replacing: StyleReferenceWriter.Source?,
    ): StyleReferenceWriter.Resolved? {
        val input = command.reference
        val failure = when {
            input != null && (propertyType != "component_style" || command.tokenId != null) -> "reference_not_allowed"
            propertyType == "component_style" && input == null && !command.value.isNullOrBlank() -> "reference_required"
            else -> null
        }
        if (failure != null) {
            throw EditorRuleViolationException(failure, "Выберите совместимое вложенное оформление без токена")
        }
        if (input == null) return null
        val resolved = StyleReferenceWriter.resolve(projectId, systemAdmin, appearance, input, replacing)
        validateCoreReference(command.scope.propertyId, resolved.target)
        return resolved
    }

    // ---- поиск, создание, обновление -------------------------------------------------------------------------

    /** Строка области в том же состоянии: наборы сравниваются по именам, а не по идентификатору (см. «тени»). */
    private fun find(appearanceId: UUID, scope: Scope, stateSetId: UUID): Pair<Row, UUID>? {
        val rows = rowsOf(appearanceId, scope)
        // Обычный случай — тот же набор: без чтения наборов и состояний.
        rows.firstOrNull { it.second == stateSetId }?.let { return it }
        val keys = EditorSupport.stateKeys(rows.map { it.second } + stateSetId)
        val wanted = keys[stateSetId]
        return rows.firstOrNull { keys[it.second] == wanted }
    }

    /** Строки значений свойства в области с их наборами состояний. */
    private fun rowsOf(appearanceId: UUID, scope: Scope): List<Pair<Row, UUID>> = when (scope.kind) {
        EditorValueKind.INVARIANT -> InvariantPropertyValuesTable.selectAll().where {
            (InvariantPropertyValuesTable.appearanceId eq appearanceId) and
                (InvariantPropertyValuesTable.propertyId eq scope.propertyId)
        }.map {
            Row(EditorValueKind.INVARIANT, it[InvariantPropertyValuesTable.id]) to
                it[InvariantPropertyValuesTable.stateSetId]
        }
        EditorValueKind.VARIATION -> VariationPropertyValuesTable.selectAll().where {
            (VariationPropertyValuesTable.appearanceId eq appearanceId) and
                (VariationPropertyValuesTable.propertyId eq scope.propertyId) and
                (VariationPropertyValuesTable.styleId eq scope.styleIds.single())
        }.map {
            Row(EditorValueKind.VARIATION, it[VariationPropertyValuesTable.id]) to
                it[VariationPropertyValuesTable.stateSetId]
        }
        EditorValueKind.COMBINATION -> combinationRows(appearanceId, scope)
    }

    /** Сочетания области находятся по составу стилей, а не по ключу: ключ мог быть записан другим порядком. */
    private fun combinationRows(appearanceId: UUID, scope: Scope): List<Pair<Row, UUID>> {
        val rows = StyleCombinationsTable.selectAll().where {
            (StyleCombinationsTable.appearanceId eq appearanceId) and
                (StyleCombinationsTable.propertyId eq scope.propertyId)
        }.toList()
        if (rows.isEmpty()) return emptyList()
        val members = StyleCombinationMembersTable.selectAll()
            .where { StyleCombinationMembersTable.combinationId inList rows.map { it[StyleCombinationsTable.id] } }
            .groupBy({ it[StyleCombinationMembersTable.combinationId] }, { it[StyleCombinationMembersTable.styleId] })
        val wanted = scope.styleIds.toSet()
        return rows.filter { members[it[StyleCombinationsTable.id]].orEmpty().toSet() == wanted }.map {
            Row(EditorValueKind.COMBINATION, it[StyleCombinationsTable.id]) to it[StyleCombinationsTable.stateSetId]
        }
    }

    private fun nextPosition(appearanceId: UUID, scope: Scope): Int {
        val positions = when (scope.kind) {
            EditorValueKind.INVARIANT -> rowsOf(appearanceId, scope).map { (row, _) ->
                InvariantPropertyValuesTable.selectAll().where { InvariantPropertyValuesTable.id eq row.id }
                    .single()[InvariantPropertyValuesTable.position]
            }
            EditorValueKind.VARIATION -> rowsOf(appearanceId, scope).map { (row, _) ->
                VariationPropertyValuesTable.selectAll().where { VariationPropertyValuesTable.id eq row.id }
                    .single()[VariationPropertyValuesTable.position]
            }
            EditorValueKind.COMBINATION -> rowsOf(appearanceId, scope).map { (row, _) ->
                StyleCombinationsTable.selectAll().where { StyleCombinationsTable.id eq row.id }
                    .single()[StyleCombinationsTable.position]
            }
        }
        return positions.maxOrNull()?.plus(1) ?: 0
    }

    @Suppress("LongParameterList")
    private fun create(
        designSystemId: UUID,
        componentId: UUID,
        appearanceId: UUID,
        scope: Scope,
        stateSetId: UUID,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ): Row {
        val position = nextPosition(appearanceId, scope)
        return when (scope.kind) {
            EditorValueKind.INVARIANT ->
                createInvariant(
                    designSystemId,
                    componentId,
                    appearanceId,
                    scope,
                    stateSetId,
                    position,
                    command,
                    literal,
                )
            EditorValueKind.VARIATION ->
                createVariation(designSystemId, appearanceId, scope, stateSetId, position, command, literal)
            EditorValueKind.COMBINATION ->
                createCombination(designSystemId, appearanceId, scope, stateSetId, position, command, literal)
        }
    }

    @Suppress("LongParameterList")
    private fun createInvariant(
        designSystemId: UUID,
        componentId: UUID,
        appearanceId: UUID,
        scope: Scope,
        stateSetId: UUID,
        position: Int,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ): Row {
        val id = StableInvariantPropertyValuesTable.insertReturning {
            it[propertyId] = scope.propertyId
            it[StableInvariantPropertyValuesTable.designSystemId] = designSystemId
            it[StableInvariantPropertyValuesTable.componentId] = componentId
            it[StableInvariantPropertyValuesTable.appearanceId] = appearanceId
        }.single()[StableInvariantPropertyValuesTable.id]
        InvariantPropertyValueRevisionsTable.replaceRevision(
            InvariantPropertyValueRevisionsTable.entityId,
            id,
            designSystemId,
        ) {
            it[tokenId] = command.tokenId
            it[value] = literal
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[InvariantPropertyValueRevisionsTable.position] = position
            it[InvariantPropertyValueRevisionsTable.stateSetId] = stateSetId
        }
        return Row(EditorValueKind.INVARIANT, id)
    }

    @Suppress("LongParameterList")
    private fun createVariation(
        designSystemId: UUID,
        appearanceId: UUID,
        scope: Scope,
        stateSetId: UUID,
        position: Int,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ): Row {
        val id = StableVariationPropertyValuesTable.insertReturning {
            it[propertyId] = scope.propertyId
            it[styleId] = scope.styleIds.single()
            it[StableVariationPropertyValuesTable.appearanceId] = appearanceId
            it[StableVariationPropertyValuesTable.designSystemId] = designSystemId
        }.single()[StableVariationPropertyValuesTable.id]
        VariationPropertyValueRevisionsTable.replaceRevision(
            VariationPropertyValueRevisionsTable.entityId,
            id,
            designSystemId,
        ) {
            it[tokenId] = command.tokenId
            it[value] = literal
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[VariationPropertyValueRevisionsTable.position] = position
            it[VariationPropertyValueRevisionsTable.stateSetId] = stateSetId
        }
        return Row(EditorValueKind.VARIATION, id)
    }

    @Suppress("LongParameterList")
    private fun createCombination(
        designSystemId: UUID,
        appearanceId: UUID,
        scope: Scope,
        stateSetId: UUID,
        position: Int,
        command: AppearanceEditorRepository.PropertyValueSet,
        literal: String?,
    ): Row {
        val id = StableStyleCombinationsTable.insertReturning {
            it[propertyId] = scope.propertyId
            it[StableStyleCombinationsTable.appearanceId] = appearanceId
            it[StableStyleCombinationsTable.designSystemId] = designSystemId
        }.single()[StableStyleCombinationsTable.id]
        StyleCombinationRevisionsTable.replaceRevision(StyleCombinationRevisionsTable.entityId, id, designSystemId) {
            it[combinationKey] = EditorSupport.combinationKey(scope.styleIds)
            it[value] = literal.orEmpty()
            it[tokenId] = command.tokenId
            it[alpha] = command.alpha
            it[adjustment] = command.adjustment
            it[StyleCombinationRevisionsTable.position] = position
            it[StyleCombinationRevisionsTable.stateSetId] = stateSetId
        }
        scope.styleIds.sorted().forEach { styleId ->
            val memberId = StableStyleCombinationMembersTable.insertReturning {
                it[combinationId] = id
                it[StableStyleCombinationMembersTable.designSystemId] = designSystemId
            }.single()[StableStyleCombinationMembersTable.id]
            StyleCombinationMemberRevisionsTable.replaceRevision(
                StyleCombinationMemberRevisionsTable.entityId,
                memberId,
                designSystemId,
            ) { it[StyleCombinationMemberRevisionsTable.styleId] = styleId }
        }
        return Row(EditorValueKind.COMBINATION, id)
    }

    private fun update(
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

    private fun move(designSystemId: UUID, row: Row, position: Int) {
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

    private fun remove(designSystemId: UUID, row: Row) {
        lockRows(designSystemId, listOf(row))
        StyleReferenceWriter.existing(source(row))?.let { StyleReferenceWriter.removeWithStyles(designSystemId, it) }
        when (row.kind) {
            EditorValueKind.INVARIANT -> removeInvariant(designSystemId, row)
            EditorValueKind.VARIATION -> removeVariation(designSystemId, row)
            EditorValueKind.COMBINATION -> removeCombination(designSystemId, row)
        }
    }

    /** Удаляет платформенные поправки значения инварианта или вариации [row]; у пересечения их нет. */
    private fun removeAdjustments(designSystemId: UUID, row: Row) {
        when (row.kind) {
            EditorValueKind.INVARIANT -> removeInvariantAdjustments(designSystemId, row)
            EditorValueKind.VARIATION -> removeVariationAdjustments(designSystemId, row)
            EditorValueKind.COMBINATION -> Unit
        }
    }

    private fun removeInvariantAdjustments(designSystemId: UUID, row: Row) {
        val adjustments = InvariantPlatformParamAdjustmentsTable.selectAll()
            .where { InvariantPlatformParamAdjustmentsTable.ipvId eq row.id }.toList()
        lock(designSystemId, "invariant-platform-param-adjustment", adjustments) {
            it[InvariantPlatformParamAdjustmentsTable.id]
        }
        adjustments.forEach { EditorWrites.removeInvariantAdjustment(designSystemId, it) }
    }

    private fun removeVariationAdjustments(designSystemId: UUID, row: Row) {
        val adjustments = VariationPlatformParamAdjustmentsTable.selectAll()
            .where { VariationPlatformParamAdjustmentsTable.vpvId eq row.id }.toList()
        lock(designSystemId, "variation-platform-param-adjustment", adjustments) {
            it[VariationPlatformParamAdjustmentsTable.id]
        }
        adjustments.forEach { EditorWrites.removeVariationAdjustment(designSystemId, it) }
    }

    private fun removeInvariant(designSystemId: UUID, row: Row) {
        removeInvariantAdjustments(designSystemId, row)
        EditorWrites.removeInvariantValue(
            designSystemId,
            InvariantPropertyValuesTable.selectAll().where { InvariantPropertyValuesTable.id eq row.id }.single(),
        )
    }

    private fun removeVariation(designSystemId: UUID, row: Row) {
        removeVariationAdjustments(designSystemId, row)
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

    private fun lock(designSystemId: UUID, type: String, rows: List<ResultRow>, id: (ResultRow) -> UUID) {
        check(lockDraftSubjects(designSystemId, type, rows.map(id)))
    }

    private fun lockRows(designSystemId: UUID, rows: List<Row>) {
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
    private fun storedValue(row: Row): String? = when (row.kind) {
        EditorValueKind.INVARIANT -> InvariantPropertyValuesTable.selectAll()
            .where { InvariantPropertyValuesTable.id eq row.id }.singleOrNull()?.get(InvariantPropertyValuesTable.value)
        EditorValueKind.VARIATION -> VariationPropertyValuesTable.selectAll()
            .where { VariationPropertyValuesTable.id eq row.id }.singleOrNull()?.get(VariationPropertyValuesTable.value)
        EditorValueKind.COMBINATION -> null
    }

    private fun source(row: Row): StyleReferenceWriter.Source = when (row.kind) {
        EditorValueKind.INVARIANT -> StyleReferenceWriter.Source.Invariant(row.id)
        EditorValueKind.VARIATION -> StyleReferenceWriter.Source.Variation(row.id)
        EditorValueKind.COMBINATION -> StyleReferenceWriter.Source.Combination(row.id)
    }

    /** Связывает свойство с вариациями осей области в каталоге, как это делает импорт. */
    private fun linkProperty(propertyId: UUID, variationIds: List<UUID>) {
        variationIds.forEach { variationId -> VariationWrites.linkProperty(propertyId, variationId) }
    }
}
