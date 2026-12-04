package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.EditorRuleViolationException
import com.dsbuilder.ds.components.domain.EnumPropertyRules
import com.dsbuilder.ds.components.domain.PropertyDeclarationViolation
import com.dsbuilder.ds.components.domain.PropertyDefinition
import com.dsbuilder.ds.components.domain.PropertyValueViolation
import com.dsbuilder.ds.components.domain.StoredPropertyValue
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/**
 * Проверка значения свойства `enum` по правилам [EnumPropertyRules] в транзакции записи. Её вызывают все пути
 * записи значений: операции редактора, старые ручки значений и пересечений, импорт конфигурации, дублирование и
 * сиды. Значения свойств других типов не проверяются.
 */
internal object EnumValueGuard {
    /** Код отказа: значение не из списка или не литерал. */
    const val INVALID_ENUM_VALUE = "invalid_enum_value"

    /** Код отказа объявления свойства: список значений, значение по умолчанию или смена типа. */
    const val INVALID_ENUM_DECLARATION = "invalid_enum_declaration"

    /** Проверяет [value] свойства [propertyId]; неизвестное свойство и свойство не `enum` не проверяются. */
    fun check(propertyId: UUID, value: StoredPropertyValue) {
        check(PropertyRows.row(propertyId) ?: return, value)
    }

    /** Признак свойства `enum`; неизвестное свойство — не `enum`. */
    fun isEnum(
        propertyId: UUID,
    ): Boolean = PropertyRows.row(propertyId)?.get(PropertiesTable.type) == PropertyTypeDb.ENUM

    /** Проверяет [value] свойства из строки [property] таблицы `properties`. */
    fun check(property: ResultRow, value: StoredPropertyValue) {
        if (property[PropertiesTable.type] != PropertyTypeDb.ENUM) return
        require(definition(property), value)
    }

    /** Отклоняет [value] свойства [property] при нарушении правил `enum`. */
    fun require(property: PropertyDefinition, value: StoredPropertyValue) {
        EnumPropertyRules.validateValue(property, value)?.let { throw violation(it) }
    }

    /** Свойства `enum` компонента [componentId] по идентификатору: для путей, которые пишут много значений. */
    fun definitions(componentId: UUID): Map<UUID, PropertyDefinition> = PropertiesTable.select(
        PropertiesTable.id,
        PropertiesTable.name,
        PropertiesTable.type,
        PropertiesTable.enumValues,
    ).where { (PropertiesTable.componentId eq componentId) and (PropertiesTable.type eq PropertyTypeDb.ENUM) }
        .associate { it[PropertiesTable.id] to definition(it) }

    /** Объявление свойства из строки таблицы `properties`. */
    fun definition(row: ResultRow) = PropertyDefinition(
        row[PropertiesTable.name],
        row[PropertiesTable.type].wireValue,
        row[PropertiesTable.enumValues],
    )

    /**
     * Значение для проверки из полей хранимой записи. Токен проверка отклоняет раньше литерала, поэтому литерал при
     * токене не маскируется.
     */
    fun stored(tokenId: UUID?, value: String?, alpha: String?, adjustment: String?, stateSetId: UUID?) =
        StoredPropertyValue(value, tokenId != null, alpha, adjustment, hasStates(stateSetId))

    /**
     * Значение для проверки с учётом платформенных поправок: собственная поправка записи или, если её нет, метка
     * [PLATFORM_ADJUSTMENT] при [platformAdjusted]. Правилу `enum` важно только наличие поправки.
     */
    fun stored(
        tokenId: UUID?,
        value: String?,
        alpha: String?,
        adjustment: String?,
        stateSetId: UUID?,
        platformAdjusted: Boolean,
    ) = stored(
        tokenId,
        value,
        alpha,
        adjustment?.takeIf { it.isNotEmpty() } ?: PLATFORM_ADJUSTMENT.takeIf { platformAdjusted },
        stateSetId,
    )

    /**
     * Отклоняет платформенную поправку к значению инварианта [ipvId]: у литерала `enum` поправки быть не может.
     * Значение свойства другого типа не проверяется.
     */
    fun checkInvariantAdjustment(ipvId: UUID) {
        val row = InvariantPropertyValuesTable.selectAll().where { InvariantPropertyValuesTable.id eq ipvId }
            .singleOrNull() ?: return
        check(
            row[InvariantPropertyValuesTable.propertyId],
            with(InvariantPropertyValuesTable) {
                stored(row[tokenId], row[value], row[alpha], row[adjustment], row[stateSetId], platformAdjusted = true)
            },
        )
    }

    /** Отклоняет платформенную поправку к значению вариации [vpvId], как [checkInvariantAdjustment]. */
    fun checkVariationAdjustment(vpvId: UUID) {
        val row = VariationPropertyValuesTable.selectAll().where { VariationPropertyValuesTable.id eq vpvId }
            .singleOrNull() ?: return
        check(
            row[VariationPropertyValuesTable.propertyId],
            with(VariationPropertyValuesTable) {
                stored(row[tokenId], row[value], row[alpha], row[adjustment], row[stateSetId], platformAdjusted = true)
            },
        )
    }

    /** Признак непустого набора состояний [stateSetId]. */
    fun hasStates(stateSetId: UUID?): Boolean = stateSetId != null && stateSetId != ComponentStateSetsTable.EMPTY_ID

    /** Отказ `400` с кодом [INVALID_ENUM_VALUE], именем свойства и списком допустимых значений. */
    fun violation(violation: PropertyValueViolation): EditorRuleViolationException {
        val details = buildMap {
            put("property", violation.property)
            when (violation) {
                is PropertyValueViolation.NotInEnum -> violation.value?.let { put("value", it) }
                is PropertyValueViolation.LiteralOnly -> put("field", violation.field)
            }
        }
        return EditorRuleViolationException(
            INVALID_ENUM_VALUE,
            EnumPropertyRules.message(violation),
            invalid = true,
            details = details,
            listDetails = mapOf("allowed" to violation.allowed),
        )
    }

    /** Отказ `400` объявления свойства с кодом [INVALID_ENUM_DECLARATION]. */
    fun declaration(violation: PropertyDeclarationViolation) = EditorRuleViolationException(
        INVALID_ENUM_DECLARATION,
        violation.message,
        invalid = true,
    )
}

/** Метка платформенной поправки для проверки записи `enum`: правилу важно только наличие поправки. */
internal const val PLATFORM_ADJUSTMENT = "platform"
