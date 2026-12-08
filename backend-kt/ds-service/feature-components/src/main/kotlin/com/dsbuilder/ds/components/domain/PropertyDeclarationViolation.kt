package com.dsbuilder.ds.components.domain

/** Нарушение правила объявления свойства: список значений, значение по умолчанию или смена типа. */
sealed interface PropertyDeclarationViolation {
    /** Безопасное сообщение для клиента. */
    val message: String

    /** У `enum` нет списка значений или он пуст. */
    data object MissingValues : PropertyDeclarationViolation {
        override val message = "An enum property requires a non-empty list of values"
    }

    /** Список значений передан для типа, у которого его нет. */
    data class ValuesNotAllowed(/** Тип свойства. */ val type: String) : PropertyDeclarationViolation {
        override val message = "Only enum properties carry a list of values, not '$type'"
    }

    /** В списке есть пустые или повторяющиеся значения. */
    data object InvalidValues : PropertyDeclarationViolation {
        override val message = "Enum values must be non-blank and distinct"
    }

    /** Значение по умолчанию не входит в список. */
    data class DefaultNotInValues(
        /** Значение по умолчанию. */
        val defaultValue: String,
        /** Допустимые значения. */
        val allowed: List<String>,
    ) : PropertyDeclarationViolation {
        override val message = "The default value '$defaultValue' is not one of ${allowed.joinToString()}"
    }

    /** Тип меняется с `enum` или на `enum` у свойства, у которого уже есть значения. */
    data class TypeChangeWithValues(
        /** Текущий тип. */
        val from: String,
        /** Новый тип. */
        val to: String,
    ) : PropertyDeclarationViolation {
        override val message = "The type of a property with values cannot change from '$from' to '$to'"
    }
}
