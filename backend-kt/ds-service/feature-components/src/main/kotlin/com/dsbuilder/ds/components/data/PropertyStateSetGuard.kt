package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.EditorRuleViolationException
import com.dsbuilder.ds.components.domain.StateNames
import com.dsbuilder.ds.components.domain.StateSetRule
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.alias
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.select
import java.util.UUID

/**
 * Проверка набора состояний значения по признаку свойства (правило [StateSetRule]). Вызывается в транзакции
 * записи, по версии Core, выбранной на момент записи. Удаление, переупорядочивание,
 * копирование и импорт конфигураций проверку не вызывают.
 */
internal object PropertyStateSetGuard {
    /** Отклоняет набор [stateSetId] свойства [propertyId]: `state_not_in_component` или `states_not_supported`. */
    fun requireAllowedSet(propertyId: UUID, stateSetId: UUID) {
        // Значение без состояний — большинство записей автосохранения: проверять нечего, запросов нет.
        if (stateSetId == ComponentStateSetsTable.EMPTY_ID) return
        val stateIds = ComponentStateSetsTable.select(ComponentStateSetsTable.stateIds)
            .where { ComponentStateSetsTable.id eq stateSetId }
            .singleOrNull()?.get(ComponentStateSetsTable.stateIds) ?: return
        requireAllowed(propertyId, stateIds)
    }

    /** Отклоняет набор состояний [stateIds] для свойства [propertyId]. */
    fun requireAllowed(propertyId: UUID, stateIds: List<UUID>) {
        if (stateIds.isEmpty()) return
        val property = PropertyRows.row(propertyId) ?: return
        val componentId = property[PropertiesTable.componentId]
        val combinations = property[PropertiesTable.stateCombinations]
        val set = scoped(stateIds.distinct(), componentId)
        val supported = if (combinations == null) null else supportedStates(propertyId)
        when (StateSetRule.check(componentId, supported, combinations == true, set)) {
            StateSetRule.Verdict.ALLOWED -> Unit
            StateSetRule.Verdict.FOREIGN_STATE -> throw EditorRuleViolationException(
                "state_not_in_component",
                "The state set contains a state of another component",
            )
            StateSetRule.Verdict.NOT_SUPPORTED -> throw EditorRuleViolationException(
                "states_not_supported",
                "The property does not support this set of states",
            )
        }
    }

    /** Набор без состояний: строка-сентинел базовой миграции с фиксированным идентификатором. */

    /** Состояния списка признака одним соединением с `states`. */
    private fun supportedStates(propertyId: UUID) = SelectedPropertySupportedStatesTable.join(
        ComponentStatesTable,
        JoinType.INNER,
        SelectedPropertySupportedStatesTable.stateId,
        ComponentStatesTable.id,
    ).select(ComponentStatesTable.componentId, ComponentStatesTable.name)
        .where { SelectedPropertySupportedStatesTable.propertyId eq propertyId }
        .map { StateNames.Scoped(it[ComponentStatesTable.componentId], it[ComponentStatesTable.name]) }

    private fun scoped(ids: List<UUID>, componentId: UUID?): List<StateNames.Scoped> {
        if (ids.isEmpty()) return emptyList()
        // Владелец относится к идентичности состояния, имя берём из выбранной версии Core.
        val stored = StableComponentStatesTable
        val states = stored.alias("stored_states")
        val selected = ComponentStatesTable
        val compose by lazy(LazyThreadSafetyMode.NONE) { isCompose(componentId) }
        return states.join(selected, JoinType.LEFT, states[stored.id], selected.id)
            .select(states[stored.componentId], states[stored.name], states[stored.previewOnly], selected.name)
            .where { states[stored.id] inList ids }
            .map { row ->
                val selectedName = row.getOrNull(selected.name)
                if (row[states[stored.previewOnly]] && (selectedName == null || !compose)) {
                    throw EditorRuleViolationException(
                        "state_not_in_component",
                        "The state is not in the selected Core",
                    )
                }
                val name = selectedName ?: row[states[stored.name]]
                StateNames.Scoped(row[states[stored.componentId]], name)
            }
    }

    private fun isCompose(componentId: UUID?): Boolean = componentId != null &&
        StableComponentsTable.select(StableComponentsTable.platform).where { StableComponentsTable.id eq componentId }
            .singleOrNull()?.get(StableComponentsTable.platform) == ComponentPlatformDb.COMPOSE
}
