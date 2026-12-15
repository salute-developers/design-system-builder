package com.dsbuilder.ds.components.domain

/**
 * Допустимость web-вариации по пропу корня ядра: имя вариации становится пропом ядра, имя стиля — его значением.
 * Та же таблица примеров проверяет `variationCoreProblem` в `js/cli` (`web-mapping/core-props.ts`).
 */
object VariationCoreRules {
    /** Имя стиля флаговой вариации. */
    const val FLAG_STYLE = "true"

    /** Код ошибки записи и проблемы отчёта совместимости. */
    const val WRITE_CODE = "VARIATION_CORE_PROP_CONFLICT"

    /** Код блокирующей проблемы отчёта совместимости. */
    const val REPORT_CODE = "CORE_VARIATION_PROP_CONFLICT"

    /**
     * Нарушение вариации [name] со стилями [styles] или null. Без описания пропсов ([core] = null) проверки нет;
     * имя, не совпадающее с пропом, и ключ `runtimeProps` допускают любые стили. Сравнение имён точное.
     */
    fun problem(core: CoreComponentProps?, name: String, styles: List<String>): VariationCoreProblem? {
        val prop = core?.props?.get(name) ?: return null
        if (name in core.runtimeKeys) return null
        return when (prop.kind) {
            CorePropKind.STRING -> null
            CorePropKind.LITERALS -> {
                val allowed = prop.values.orEmpty()
                val outside = styles.filterNot { it in allowed }
                if (outside.isEmpty()) null else VariationCoreProblem.ValuesOutside(name, outside, allowed)
            }
            CorePropKind.BOOLEAN ->
                VariationCoreProblem.BooleanNotFlag(
                    name,
                ).takeUnless { styles.isEmpty() || styles == listOf(FLAG_STYLE) }
            CorePropKind.OTHER -> VariationCoreProblem.Reserved(name)
        }
    }
}
