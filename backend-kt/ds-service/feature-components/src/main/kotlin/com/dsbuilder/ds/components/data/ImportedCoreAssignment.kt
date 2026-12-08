package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.EditorRuleViolationException
import com.dsbuilder.ds.components.domain.CoreValueCompatibility
import java.util.UUID

/** Импорт уже разрешил свойства, владельца оформления и состояния по выбранному Core. */
internal fun ComponentConfigImportContext.validateAssignment(property: UUID, tokenId: UUID?, literal: String?) {
    val type = propertyTypes.getValue(property)
    val valid = if (tokenId == null) {
        CoreValueCompatibility.literalFits(type, literal, platform.wireValue)
    } else {
        val row = tokenRows[tokenId]
        row != null && row[ComponentTokensTable.enabled] != false &&
            CoreValueCompatibility.tokenFits(type, row[ComponentTokensTable.type])
    }
    if (!valid) {
        val name = propertyRows.values.asSequence().flatMap { it.values }.first { it[PropertiesTable.id] == property }
        throw EditorRuleViolationException(
            "CORE_VALUE_TYPE_CONFLICT",
            "CORE_VALUE_TYPE_CONFLICT: ${name[PropertiesTable.name]} ожидает значение типа $type",
        )
    }
}
