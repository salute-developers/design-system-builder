package com.dsbuilder.ds.components.domain

/** Нарушение вариации по пропу ядра с тем же именем. */
sealed interface VariationCoreProblem {
    /** Проп ядра, совпавший с именем вариации. */
    val coreProp: String

    /** Значение `kind` в `details` ответа. */
    val kind: String

    /** Имя занято пропом, который не принимает строку стиля. */
    data class Reserved(override val coreProp: String) : VariationCoreProblem {
        override val kind = "reserved"
    }

    /** Булев проп под нефлаговой вариацией. */
    data class BooleanNotFlag(override val coreProp: String) : VariationCoreProblem {
        override val kind = "boolean"
    }

    /** Стили вне перечисления пропа. */
    data class ValuesOutside(
        override val coreProp: String,
        /** Стили вариации, которых нет в перечислении. */
        val styles: List<String>,
        /** Литералы пропа в порядке объявления. */
        val allowed: List<String>,
    ) : VariationCoreProblem {
        override val kind = "values"
    }
}
