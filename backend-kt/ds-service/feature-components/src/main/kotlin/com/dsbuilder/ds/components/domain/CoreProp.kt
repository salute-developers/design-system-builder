package com.dsbuilder.ds.components.domain

/** Проп корня web-компонента ядра из API-меты. */
data class CoreProp(
    /** Имя пропа: с ним совпадает имя вариации. */
    val name: String,
    /** Вид типа пропа. */
    val kind: CorePropKind,
    /** Строковые литералы в порядке объявления; только у [CorePropKind.LITERALS]. */
    val values: List<String>? = null,
) {
    companion object {
        /**
         * Проп из меты или null: неизвестный вид, пустое имя, список не у `literals` или пустой список у `literals`.
         */
        fun of(name: String, kind: String, values: List<String>?): CoreProp? {
            val parsed = CorePropKind.fromWire(kind) ?: return null
            val valuesFit = if (parsed == CorePropKind.LITERALS) !values.isNullOrEmpty() else values == null
            return CoreProp(name, parsed, values).takeIf { name.isNotBlank() && valuesFit }
        }
    }
}
