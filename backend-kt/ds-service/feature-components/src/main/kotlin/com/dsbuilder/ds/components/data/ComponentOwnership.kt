@file:Suppress("MaxLineLength", "MultiLineIfElse", "ktlint:standard:max-line-length")

package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.appearanceVariationValues
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.appearanceVariations
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.appearances
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.combinations
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.foreignComponents
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.invariantAdjustments
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.ipvs
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.linkedComponentIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.linkedPlatformParamIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.linkedPropertyIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.members
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.ownVariations
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.platformParams
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.properties
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.propertyVariations
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableAppearanceIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableAppearanceVariationIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableCombinationIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableComponents
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableDs
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableIpvIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readablePlatformParamIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readablePropertyIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableStyleIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableVariationIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.readableVpvIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.stateSets
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.states
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.styles
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.variationAdjustments
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.variations
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.vpvs
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableAppearanceIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableAppearanceVariationIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableCombinationIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableComponentIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableDs
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableIpvIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableStyleIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableVariationIds
import com.dsbuilder.ds.components.data.ComponentOwnershipQueries.writableVpvIds
import com.dsbuilder.ds.core.data.hasDesignSystemCoreScope
import com.dsbuilder.ds.core.data.isPublicReadScope
import com.dsbuilder.ds.core.data.requestDesignSystemScope
import com.dsbuilder.ds.core.domain.ProjectId
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Expression
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** SQL ownership predicates. Each predicate scopes the resource in the statement that uses it. */
internal object ComponentOwnership {
    fun readableDesignSystem(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = requestDesignSystemScope(c) and scope(admin, c, readableDs(p))
    fun writableDesignSystem(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = requestDesignSystemScope(c) and scope(admin, c, writableDs(p))
    fun readableComponent(c: Expression<UUID>, p: ProjectId, admin: Boolean) = scope(admin, c, readableComponents(p))
    fun writableComponent(c: Expression<UUID>, p: ProjectId, admin: Boolean): Op<Boolean> = if (admin) {
        Op.TRUE
    } else {
        (c inSubQuery writableComponentIds(p)) and (c notInSubQuery foreignComponents(p))
    }

    /**
     * Компонент, данные которого в дизайн-системах проекта участник вправе менять: активная связь с дизайн-системой
     * проекта, доступной на запись. Связи с другими проектами не учитываются, это не право менять общий каталог.
     */
    fun linkedComponent(c: Expression<UUID>, p: ProjectId, admin: Boolean) = scope(admin, c, linkedComponentIds(p))

    /** Свойство компонента из [linkedComponent]: на него могут ссылаться значения, пересечения и привязки. */
    fun linkedProperty(c: Expression<UUID>, p: ProjectId, admin: Boolean) = scope(admin, c, linkedPropertyIds(p))

    /** Платформенное имя свойства из [linkedProperty]: на него ссылаются платформенные поправки значений. */
    fun linkedPlatformParam(c: Expression<UUID>, p: ProjectId, admin: Boolean) =
        scope(admin, c, linkedPlatformParamIds(p))
    fun readableVariation(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, variations(readableDs(p), readableComponents(p)))
    fun writableVariation(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, ownVariations(writableDs(p)))
    fun readableProperty(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, properties(readableComponents(p)))
    fun writableProperty(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, properties(writableComponentIds(p)))
    fun readableAppearance(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, appearances(readableDs(p), readableComponents(p)))
    fun writableAppearance(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, appearances(writableDs(p), linkedComponentIds(p)))
    fun readableAppearanceVariation(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, appearanceVariations(readableAppearanceIds(p)))
    fun writableAppearanceVariation(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, appearanceVariations(writableAppearanceIds(p)))
    fun readableAppearanceVariationValue(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, appearanceVariationValues(readableAppearanceVariationIds(p)))
    fun writableAppearanceVariationValue(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, appearanceVariationValues(writableAppearanceVariationIds(p)))
    fun readableStyle(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, styles(readableDs(p), readableVariationIds(p)))
    fun writableStyle(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, styles(writableDs(p), writableVariationIds(p)))
    fun readableStateSet(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, stateSets(readableComponents(p)))
    fun readableState(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, states(readableComponents(p)))
    fun readableStyleCombination(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, combinations(readablePropertyIds(p), readableAppearanceIds(p)))
    fun writableStyleCombination(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, combinations(linkedPropertyIds(p), writableAppearanceIds(p)))
    fun readableStyleCombinationMember(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, members(readableCombinationIds(p), readableStyleIds(p)))
    fun writableStyleCombinationMember(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, members(writableCombinationIds(p), writableStyleIds(p)))
    fun readablePlatformParam(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, platformParams(readablePropertyIds(p)))
    fun readablePropertyVariation(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, propertyVariations(readablePropertyIds(p), readableVariationIds(p)))
    fun writablePropertyVariation(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, propertyVariations(linkedPropertyIds(p), writableVariationIds(p)))
    fun readableVariationPropertyValue(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, vpvs(readablePropertyIds(p), readableStyleIds(p), readableAppearanceIds(p)))
    fun writableVariationPropertyValue(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, vpvs(linkedPropertyIds(p), writableStyleIds(p), writableAppearanceIds(p)))
    fun readableInvariantPropertyValue(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, ipvs(readablePropertyIds(p), readableDs(p), readableComponents(p), readableAppearanceIds(p)))
    fun writableInvariantPropertyValue(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, ipvs(linkedPropertyIds(p), writableDs(p), linkedComponentIds(p), writableAppearanceIds(p)))
    fun readableVariationAdjustment(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, variationAdjustments(readableVpvIds(p), readablePlatformParamIds(p)))
    fun writableVariationAdjustment(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, variationAdjustments(writableVpvIds(p), linkedPlatformParamIds(p)))
    fun readableInvariantAdjustment(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, invariantAdjustments(readableIpvIds(p), readablePlatformParamIds(p)))
    fun writableInvariantAdjustment(
        c: Expression<UUID>,
        p: ProjectId,
        admin: Boolean,
    ) = scope(admin, c, invariantAdjustments(writableIpvIds(p), linkedPlatformParamIds(p)))

    fun readableComponentIds(p: ProjectId, admin: Boolean): Set<UUID> =
        if (isPublicReadScope()) {
            readableComponents(p).mapTo(linkedSetOf()) { it[ComponentsTable.id] }
        } else if (admin || hasDesignSystemCoreScope()) {
            ComponentsTable.selectAll().mapTo(
                linkedSetOf(),
            ) {
                it[ComponentsTable.id]
            }
        } else {
            readableComponents(p).mapTo(linkedSetOf()) { it[ProjectDesignSystemComponentsTable.componentId] }
        }

    /**
     * Читаемые компоненты вместе со скрытыми из дизайн-систем проекта: связи у скрытого нет,
     * а оформление остаётся, и без него компонент нечем назвать при возврате.
     */
    fun catalogComponentIds(p: ProjectId, admin: Boolean): Set<UUID> = if (admin) {
        readableComponentIds(p, admin = true)
    } else {
        readableComponentIds(p, admin = false) + ComponentAppearancesTable
            .select(ComponentAppearancesTable.componentId)
            .where { ComponentAppearancesTable.designSystemId inSubQuery readableDs(p) }
            .map { it[ComponentAppearancesTable.componentId] }
    }
    fun writableComponentIds(
        p: ProjectId,
        admin: Boolean,
    ): Set<UUID> = if (admin) {
        ComponentsTable.selectAll().mapTo(linkedSetOf()) {
            it[ComponentsTable.id]
        }
    } else {
        writableComponentIds(p).mapTo(linkedSetOf()) { it[ProjectDesignSystemComponentsTable.componentId] }
    }

    /** Компоненты из [linkedComponent] по id: для проверок команд записи данных дизайн-системы. */
    fun linkedComponentIds(
        p: ProjectId,
        admin: Boolean,
    ): Set<UUID> = if (admin) {
        ComponentsTable.selectAll().mapTo(linkedSetOf()) { it[ComponentsTable.id] }
    } else {
        linkedComponentIds(p).mapTo(linkedSetOf()) { it[ProjectDesignSystemComponentsTable.componentId] }
    }

    fun canReadDesignSystem(p: ProjectId, a: Boolean, id: UUID) = ComponentDesignSystemsTable.selectAll().where {
        (ComponentDesignSystemsTable.id eq id) and readableDesignSystem(ComponentDesignSystemsTable.id, p, a)
    }.any()
    fun canWriteDesignSystem(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = ComponentDesignSystemsTable.selectAll().where {
        (ComponentDesignSystemsTable.id eq id) and writableDesignSystem(ComponentDesignSystemsTable.id, p, a)
    }.any()
    fun canReadVariation(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = VariationsTable.selectAll().where {
        (VariationsTable.id eq id) and readableVariation(VariationsTable.id, p, a)
    }.any()
    fun canWriteVariation(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = VariationsTable.selectAll().where {
        (VariationsTable.id eq id) and writableVariation(VariationsTable.id, p, a)
    }.any()
    fun canReadProperty(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = PropertiesTable.selectAll().where {
        (PropertiesTable.id eq id) and readableProperty(PropertiesTable.id, p, a)
    }.any()
    fun canWriteProperty(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = PropertiesTable.selectAll().where {
        (PropertiesTable.id eq id) and writableProperty(PropertiesTable.id, p, a)
    }.any()

    /** Свойство, на которое может ссылаться запись данных дизайн-системы (см. [linkedProperty]). */
    fun canUseProperty(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = PropertiesTable.selectAll().where {
        (PropertiesTable.id eq id) and linkedProperty(PropertiesTable.id, p, a)
    }.any()

    /** Платформенное имя, на которое может ссылаться поправка значения (см. [linkedPlatformParam]). */
    fun canUsePlatformParam(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = PropertyPlatformParamsTable.selectAll().where {
        (PropertyPlatformParamsTable.id eq id) and linkedPlatformParam(PropertyPlatformParamsTable.id, p, a)
    }.any()
    fun canReadAppearance(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = ComponentAppearancesTable.selectAll().where {
        (ComponentAppearancesTable.id eq id) and readableAppearance(ComponentAppearancesTable.id, p, a)
    }.any()
    fun canWriteAppearance(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = ComponentAppearancesTable.selectAll().where {
        (ComponentAppearancesTable.id eq id) and writableAppearance(ComponentAppearancesTable.id, p, a)
    }.any()
    fun canReadStyle(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = ComponentStylesTable.selectAll().where {
        (ComponentStylesTable.id eq id) and readableStyle(ComponentStylesTable.id, p, a)
    }.any()
    fun canWriteStyle(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = ComponentStylesTable.selectAll().where {
        (ComponentStylesTable.id eq id) and writableStyle(ComponentStylesTable.id, p, a)
    }.any()
    fun canReadStateSet(
        p: ProjectId,
        a: Boolean,
        id: UUID,
    ) = ComponentStateSetsTable.selectAll().where {
        (ComponentStateSetsTable.id eq id) and readableStateSet(ComponentStateSetsTable.id, p, a)
    }.any()
    fun canReadDependency(p: ProjectId, a: Boolean, id: UUID) = ComponentDependenciesTable.selectAll().where {
        (ComponentDependenciesTable.id eq id) and readableComponent(ComponentDependenciesTable.parentId, p, a) and readableComponent(ComponentDependenciesTable.childId, p, a)
    }.any()
    fun canWriteDependency(p: ProjectId, a: Boolean, id: UUID) = ComponentDependenciesTable.selectAll().where {
        (ComponentDependenciesTable.id eq id) and writableComponent(ComponentDependenciesTable.parentId, p, a) and writableComponent(ComponentDependenciesTable.childId, p, a)
    }.any()

    /** Зависимость, на которую может ссылаться конфигурация переиспользования: оба компонента из [linkedComponent]. */
    fun canUseDependency(p: ProjectId, a: Boolean, id: UUID) = ComponentDependenciesTable.selectAll().where {
        (ComponentDependenciesTable.id eq id) and linkedComponent(ComponentDependenciesTable.parentId, p, a) and linkedComponent(ComponentDependenciesTable.childId, p, a)
    }.any()
    fun canReadToken(p: ProjectId, a: Boolean, id: UUID) = ComponentTokensTable.selectAll().where {
        (ComponentTokensTable.id eq id) and requestDesignSystemScope(ComponentTokensTable.designSystemId) and
            (
                if (a) {
                    Op.TRUE
                } else {
                    ComponentTokensTable.designSystemId.isNull() or
                        (ComponentTokensTable.designSystemId inSubQuery readableDs(p))
                }
                )
    }.any()

    @Suppress("UNCHECKED_CAST")
    private fun scope(admin: Boolean, c: Expression<UUID>, ids: Query): Op<Boolean> {
        val owner = (c as? Column<*>)?.table?.columns?.find { it.name == "design_system_id" }
        val expected = if (owner == null) Op.TRUE else requestDesignSystemScope(owner as Expression<UUID>)
        return expected and if (admin) Op.TRUE else c inSubQuery ids
    }
}
