@file:Suppress("TrailingCommaOnCallSite")

package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.domain.ComponentPropertySummary
import com.dsbuilder.ds.components.domain.ComponentStyleSummary
import com.dsbuilder.ds.components.domain.ComponentVariationSummary
import com.dsbuilder.ds.components.domain.InvariantPlatformParamAdjustment
import com.dsbuilder.ds.components.domain.PropertyPlatformParam
import com.dsbuilder.ds.components.domain.PropertyStateSupport
import com.dsbuilder.ds.components.domain.PropertyVariation
import com.dsbuilder.ds.components.domain.VariationPlatformParamAdjustment
import org.jetbrains.exposed.v1.core.ResultRow

/** Преобразует строки каталога компонентов в предметные модели. */
internal object ComponentModelRows {
    fun variationModel(row: ResultRow) = ComponentVariationSummary(
        row[VariationsTable.id],
        row[VariationsTable.componentId],
        row[VariationsTable.designSystemId],
        row[VariationsTable.name],
        row[VariationsTable.description],
        row[VariationsTable.createdAt],
        row[VariationsTable.updatedAt],
    )

    fun propertyModel(row: ResultRow) = propertyModel(row, PropertiesTable)

    fun propertyModel(row: ResultRow, table: PropertyCatalogTable) = ComponentPropertySummary(
        row[table.id],
        row[table.componentId],
        row[table.name],
        row[table.type].wireValue,
        row[table.defaultValue],
        row[table.description],
        row[table.createdAt],
        row[table.updatedAt],
        row[table.stateCombinations]?.let { PropertyStateSupport(emptyList(), it) },
        row[table.enumValues],
    )

    fun componentStyle(row: ResultRow) = ComponentStyleSummary(
        row[ComponentStylesTable.id],
        row[ComponentStylesTable.designSystemId],
        row[ComponentStylesTable.variationId],
        row[ComponentStylesTable.name],
        row[ComponentStylesTable.description],
        row[ComponentStylesTable.createdAt],
        row[ComponentStylesTable.updatedAt],
    )

    fun platformParam(row: ResultRow) = platformParam(row, PropertyPlatformParamsTable)

    fun platformParam(row: ResultRow, table: PlatformParamCatalogTable) = PropertyPlatformParam(
        row[table.id],
        row[table.propertyId],
        row[table.platform].wireValue,
        row[table.name],
        row[table.deprecated],
        row[table.deprecatedMessage],
        row[table.createdAt],
        row[table.updatedAt],
    )

    fun propertyVariation(row: ResultRow) = PropertyVariation(
        row[PropertyVariationsTable.id],
        row[PropertyVariationsTable.propertyId],
        row[PropertyVariationsTable.variationId],
        row[PropertyVariationsTable.createdAt],
        row[PropertyVariationsTable.updatedAt],
    )

    fun variationAdjustment(row: ResultRow) = VariationPlatformParamAdjustment(
        row[VariationPlatformParamAdjustmentsTable.id],
        row[VariationPlatformParamAdjustmentsTable.vpvId],
        row[VariationPlatformParamAdjustmentsTable.platformParamId],
        row[VariationPlatformParamAdjustmentsTable.value],
        row[VariationPlatformParamAdjustmentsTable.template],
        row[VariationPlatformParamAdjustmentsTable.createdAt],
        row[VariationPlatformParamAdjustmentsTable.updatedAt],
    )

    fun invariantAdjustment(row: ResultRow) = InvariantPlatformParamAdjustment(
        row[InvariantPlatformParamAdjustmentsTable.id],
        row[InvariantPlatformParamAdjustmentsTable.ipvId],
        row[InvariantPlatformParamAdjustmentsTable.platformParamId],
        row[InvariantPlatformParamAdjustmentsTable.value],
        row[InvariantPlatformParamAdjustmentsTable.template],
        row[InvariantPlatformParamAdjustmentsTable.createdAt],
        row[InvariantPlatformParamAdjustmentsTable.updatedAt],
    )
}
