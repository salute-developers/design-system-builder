package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.domain.CoreProp
import com.dsbuilder.ds.components.domain.CorePropKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Проп корня ядра в `normalized_meta` релиза и в `core_release_components.core_props`: `{ name, kind, values? }`.
 * Один формат для записи (проекция меты) и чтения (проверка вариаций).
 */
@Serializable
internal data class CorePropRecord(val name: String, val kind: String, val values: List<String>? = null) {
    /** Проп домена; неизвестный вид — `other`. */
    fun toDomain() = CoreProp(name, CorePropKind.fromWire(kind) ?: CorePropKind.OTHER, values)

    companion object {
        private val json = Json { explicitNulls = false }
        private val serializer = ListSerializer(serializer())

        /** Запись пропсов домена в порядке имён. */
        fun encode(props: List<CoreProp>): JsonElement =
            json.encodeToJsonElement(
                serializer,
                props.sortedBy {
                    it.name
                }.map { CorePropRecord(it.name, it.kind.wireValue, it.values) },
            )

        /** Разбор `core_props`. */
        fun decode(text: String): List<CoreProp> = json.decodeFromString(serializer, text).map(CorePropRecord::toDomain)
    }
}
