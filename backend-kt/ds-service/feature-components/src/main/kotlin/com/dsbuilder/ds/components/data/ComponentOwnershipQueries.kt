@file:Suppress("MaxLineLength", "MultiLineIfElse", "ktlint:standard:max-line-length")

package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.data.hasDesignSystemCoreScope
import com.dsbuilder.ds.core.data.isPublicReadScope
import com.dsbuilder.ds.core.domain.ProjectId
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.notInSubQuery
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.select

/** Запросы идентификаторов, доступных проекту для чтения или записи. */
internal object ComponentOwnershipQueries {
    fun readableDs(
        p: ProjectId,
    ) = ComponentDesignSystemsTable.select(ComponentDesignSystemsTable.id).where {
        (ComponentDesignSystemsTable.projectId eq p.value) or ComponentDesignSystemsTable.projectId.isNull()
    }
    fun writableDs(
        p: ProjectId,
    ) = ComponentDesignSystemsTable.select(ComponentDesignSystemsTable.id).where {
        ComponentDesignSystemsTable.projectId eq p.value
    }
    private fun projectReadableDs(p: ProjectId) = ProjectComponentDesignSystemsTable
        .select(ProjectComponentDesignSystemsTable.id).where {
            (ProjectComponentDesignSystemsTable.projectId eq p.value) or ProjectComponentDesignSystemsTable.projectId.isNull()
        }
    private fun projectWritableDs(p: ProjectId) = ProjectComponentDesignSystemsTable
        .select(ProjectComponentDesignSystemsTable.id).where { ProjectComponentDesignSystemsTable.projectId eq p.value }
    fun readableComponents(
        p: ProjectId,
    ) = if (isPublicReadScope()) {
        ComponentsTable.select(ComponentsTable.id).where {
            (ComponentsTable.id inSubQuery DesignSystemComponentsTable.select(DesignSystemComponentsTable.componentId)) or
                (ComponentsTable.id inSubQuery ComponentAppearancesTable.select(ComponentAppearancesTable.componentId))
        }
    } else if (hasDesignSystemCoreScope()) {
        ComponentsTable.select(ComponentsTable.id)
    } else {
        ProjectDesignSystemComponentsTable.select(ProjectDesignSystemComponentsTable.componentId).where {
            ProjectDesignSystemComponentsTable.designSystemId inSubQuery projectReadableDs(p)
        }
    }
    private fun writableComponents(
        p: ProjectId,
    ) = ProjectDesignSystemComponentsTable.select(ProjectDesignSystemComponentsTable.componentId).where {
        ProjectDesignSystemComponentsTable.designSystemId inSubQuery projectWritableDs(p)
    }
    fun foreignComponents(
        p: ProjectId,
    ) = ProjectDesignSystemComponentsTable.innerJoin(
        ProjectComponentDesignSystemsTable,
    ).select(ProjectDesignSystemComponentsTable.componentId).where {
        (ProjectComponentDesignSystemsTable.projectId neq p.value) or ProjectComponentDesignSystemsTable.projectId.isNull()
    }

    /**
     * Компоненты с активной связью с дизайн-системой проекта, доступной на запись. Основа права на данные одной
     * дизайн-системы (оформления, значения, пересечения, поправки): связи компонента с другими проектами на него не
     * влияют, в отличие от [writableComponentIds] для общего каталога.
     */
    fun linkedComponentIds(p: ProjectId) = writableComponents(p)
    fun linkedPropertyIds(p: ProjectId) = properties(linkedComponentIds(p))
    fun linkedPlatformParamIds(p: ProjectId) = platformParams(linkedPropertyIds(p))

    /** Компоненты общего каталога, которые проект вправе менять: без связей с дизайн-системами других проектов. */
    fun writableComponentIds(
        p: ProjectId,
    ) = writableComponents(p).adjustWhere {
        ProjectDesignSystemComponentsTable.componentId notInSubQuery foreignComponents(p)
    }
    fun variations(
        d: Query,
        c: Query,
    ) = VariationsTable.select(VariationsTable.id).where {
        (VariationsTable.designSystemId inSubQuery d) and (VariationsTable.componentId inSubQuery c)
    }

    /** Ось принадлежит одной дизайн-системе: право записи в систему не зависит от других систем компонента. */
    fun ownVariations(
        d: Query,
    ) = VariationsTable.select(VariationsTable.id).where { VariationsTable.designSystemId inSubQuery d }
    fun properties(
        c: Query,
    ) = PropertiesTable.select(PropertiesTable.id).where { PropertiesTable.componentId inSubQuery c }
    fun appearances(
        d: Query,
        c: Query,
    ) = ComponentAppearancesTable.select(ComponentAppearancesTable.id).where {
        (ComponentAppearancesTable.designSystemId inSubQuery d) and (ComponentAppearancesTable.componentId inSubQuery c)
    }
    fun appearanceVariations(
        a: Query,
    ) = AppearanceVariationsTable.select(AppearanceVariationsTable.id).where {
        AppearanceVariationsTable.appearanceId inSubQuery a
    }
    fun appearanceVariationValues(
        a: Query,
    ) = AppearanceVariationValuesTable.select(AppearanceVariationValuesTable.id).where {
        AppearanceVariationValuesTable.appearanceVariationId inSubQuery a
    }
    fun styles(
        d: Query,
        v: Query,
    ) = ComponentStylesTable.select(ComponentStylesTable.id).where {
        (ComponentStylesTable.designSystemId inSubQuery d) and (ComponentStylesTable.variationId inSubQuery v)
    }
    fun stateSets(
        c: Query,
    ) = ComponentStateSetsTable.select(ComponentStateSetsTable.id).where {
        ComponentStateSetsTable.ownerComponentId.isNull() or (ComponentStateSetsTable.ownerComponentId inSubQuery c)
    }
    fun states(
        c: Query,
    ) = ComponentStatesTable.select(ComponentStatesTable.id).where {
        ComponentStatesTable.componentId.isNull() or (ComponentStatesTable.componentId inSubQuery c)
    }
    fun combinations(
        p: Query,
        a: Query,
    ) = StyleCombinationsTable.select(StyleCombinationsTable.id).where {
        (StyleCombinationsTable.propertyId inSubQuery p) and (StyleCombinationsTable.appearanceId inSubQuery a)
    }
    fun members(
        c: Query,
        s: Query,
    ) = StyleCombinationMembersTable.select(StyleCombinationMembersTable.id).where {
        (StyleCombinationMembersTable.combinationId inSubQuery c) and (StyleCombinationMembersTable.styleId inSubQuery s)
    }
    fun platformParams(
        p: Query,
    ) = PropertyPlatformParamsTable.select(PropertyPlatformParamsTable.id).where {
        PropertyPlatformParamsTable.propertyId inSubQuery p
    }
    fun propertyVariations(
        p: Query,
        v: Query,
    ) = PropertyVariationsTable.select(PropertyVariationsTable.id).where {
        (PropertyVariationsTable.propertyId inSubQuery p) and (PropertyVariationsTable.variationId inSubQuery v)
    }
    fun vpvs(
        p: Query,
        s: Query,
        a: Query,
    ) = VariationPropertyValuesTable.select(VariationPropertyValuesTable.id).where {
        (VariationPropertyValuesTable.propertyId inSubQuery p) and (VariationPropertyValuesTable.styleId inSubQuery s) and (VariationPropertyValuesTable.appearanceId inSubQuery a)
    }
    fun ipvs(
        p: Query,
        d: Query,
        c: Query,
        a: Query,
    ) = InvariantPropertyValuesTable.select(InvariantPropertyValuesTable.id).where {
        (InvariantPropertyValuesTable.propertyId inSubQuery p) and (InvariantPropertyValuesTable.designSystemId inSubQuery d) and (InvariantPropertyValuesTable.componentId inSubQuery c) and (InvariantPropertyValuesTable.appearanceId inSubQuery a)
    }
    fun variationAdjustments(
        v: Query,
        p: Query,
    ) = VariationPlatformParamAdjustmentsTable.select(VariationPlatformParamAdjustmentsTable.id).where {
        (VariationPlatformParamAdjustmentsTable.vpvId inSubQuery v) and (VariationPlatformParamAdjustmentsTable.platformParamId inSubQuery p)
    }
    fun invariantAdjustments(
        v: Query,
        p: Query,
    ) = InvariantPlatformParamAdjustmentsTable.select(InvariantPlatformParamAdjustmentsTable.id).where {
        (InvariantPlatformParamAdjustmentsTable.ipvId inSubQuery v) and (InvariantPlatformParamAdjustmentsTable.platformParamId inSubQuery p)
    }
    fun readableVariationIds(p: ProjectId) = variations(readableDs(p), readableComponents(p))
    fun writableVariationIds(p: ProjectId) = ownVariations(writableDs(p))
    fun readablePropertyIds(p: ProjectId) = properties(readableComponents(p))
    fun readableAppearanceIds(p: ProjectId) = appearances(readableDs(p), readableComponents(p))
    fun writableAppearanceIds(p: ProjectId) = appearances(writableDs(p), linkedComponentIds(p))
    fun readableAppearanceVariationIds(p: ProjectId) = appearanceVariations(readableAppearanceIds(p))
    fun writableAppearanceVariationIds(p: ProjectId) = appearanceVariations(writableAppearanceIds(p))
    fun readableStyleIds(p: ProjectId) = styles(readableDs(p), readableVariationIds(p))
    fun writableStyleIds(p: ProjectId) = styles(writableDs(p), writableVariationIds(p))
    fun readableCombinationIds(p: ProjectId) = combinations(readablePropertyIds(p), readableAppearanceIds(p))
    fun writableCombinationIds(p: ProjectId) = combinations(linkedPropertyIds(p), writableAppearanceIds(p))
    fun readablePlatformParamIds(p: ProjectId) = platformParams(readablePropertyIds(p))
    fun readableVpvIds(
        p: ProjectId,
    ) = vpvs(readablePropertyIds(p), readableStyleIds(p), readableAppearanceIds(p))
    fun writableVpvIds(
        p: ProjectId,
    ) = vpvs(linkedPropertyIds(p), writableStyleIds(p), writableAppearanceIds(p))
    fun readableIpvIds(
        p: ProjectId,
    ) = ipvs(readablePropertyIds(p), readableDs(p), readableComponents(p), readableAppearanceIds(p))
    fun writableIpvIds(
        p: ProjectId,
    ) = ipvs(linkedPropertyIds(p), writableDs(p), linkedComponentIds(p), writableAppearanceIds(p))
}
