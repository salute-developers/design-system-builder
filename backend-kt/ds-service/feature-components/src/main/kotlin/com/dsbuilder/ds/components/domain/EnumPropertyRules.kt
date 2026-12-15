package com.dsbuilder.ds.components.domain

/**
 * Правила свойства `enum` — рантайм-пропа ядра: значение из закрытого списка, которое передаётся в компонент
 * как проп. Проверку вызывают все пути записи значений и ручки модели свойств; от признака поддержки состояний
 * она не зависит.
 */
object EnumPropertyRules {
    /** Тип свойства в словаре ds-service. */
    const val TYPE = "enum"

    /** Проверяет объявление свойства [type] со списком [values] и значением по умолчанию [defaultValue]. */
    fun validateDeclaration(type: String, values: List<String>?, defaultValue: String?): PropertyDeclarationViolation? {
        if (type != TYPE) return values?.let { PropertyDeclarationViolation.ValuesNotAllowed(type) }
        return when {
            values.isNullOrEmpty() -> PropertyDeclarationViolation.MissingValues
            values.any(String::isBlank) || values.distinct().size != values.size ->
                PropertyDeclarationViolation.InvalidValues
            defaultValue != null && defaultValue !in values ->
                PropertyDeclarationViolation.DefaultNotInValues(defaultValue, values)
            else -> null
        }
    }

    /** Смена типа с `enum` или на `enum` запрещена, если у свойства уже есть значения ([hasValues]). */
    fun validateTypeChange(currentType: String, nextType: String, hasValues: Boolean): PropertyDeclarationViolation? {
        val crossesEnum = currentType != nextType && (currentType == TYPE || nextType == TYPE)
        return if (crossesEnum && hasValues) {
            PropertyDeclarationViolation.TypeChangeWithValues(currentType, nextType)
        } else {
            null
        }
    }

    /** Проверяет значение [value] свойства [property]; у свойства не `enum` нарушений нет. */
    fun validateValue(property: PropertyDefinition, value: StoredPropertyValue): PropertyValueViolation? {
        if (property.type != TYPE) return null
        val allowed = property.enumValues.orEmpty()
        val field = when {
            value.tokenReference -> "tokenId"
            !value.alpha.isNullOrEmpty() -> "alpha"
            !value.adjustment.isNullOrEmpty() -> "adjustment"
            value.states -> "states"
            else -> null
        }
        return when {
            field != null -> PropertyValueViolation.LiteralOnly(property.name, field, allowed)
            value.value == null || value.value !in allowed ->
                PropertyValueViolation.NotInEnum(property.name, value.value, allowed)
            else -> null
        }
    }

    /** Сообщение нарушения [violation] для клиента. */
    fun message(violation: PropertyValueViolation): String = when (violation) {
        is PropertyValueViolation.NotInEnum ->
            "The value '${violation.value.orEmpty()}' of '${violation.property}' is not one of " +
                violation.allowed.joinToString()
        is PropertyValueViolation.LiteralOnly ->
            "The enum property '${violation.property}' takes a literal only, without '${violation.field}'"
    }
}
