package com.dsbuilder.ds.components.domain

/**
 * Вид пропа корня web-компонента ядра из API-меты (`coreProps`): [STRING] — проп вариации (соглашение ядра),
 * [LITERALS] — перечисление строковых литералов, [BOOLEAN] — булев, [OTHER] — остальное, включая атрибуты HTML.
 */
enum class CorePropKind(
    /** Значение `kind` в мете и в `core_release_components.core_props`. */
    val wireValue: String,
) {
    STRING("string"),
    LITERALS("literals"),
    BOOLEAN("boolean"),
    OTHER("other"),
    ;

    companion object {
        /** Вид по значению меты или null для неизвестного. */
        fun fromWire(value: String): CorePropKind? = entries.firstOrNull { it.wireValue == value }
    }
}
