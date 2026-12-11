package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ImportComponentConfig
import com.dsbuilder.ds.components.domain.ComponentConfig
import com.dsbuilder.ds.components.domain.EnumPropertyRules
import kotlinx.serialization.json.JsonPrimitive

/** Чтение осей, типов и значений свойств из конфигурации импорта. */
internal object ImportConfigValues {
    fun invalidType(entry: ImportComponentConfig.Entry) = allProperties(entry.config)
        .flatMap { listOf(it.type) + it.states.mapNotNull(ComponentConfig.State::type) }
        .firstOrNull { it !in valueTypes }

    /**
     * Оси конфигурации по порядку: объявленные вариации, затем оси, заданные только в `targets`. Ось `trailingAxisId`
     * (`view`, добавленная импортом) ставится последней.
     */
    fun axes(config: ComponentConfig, trailingAxisId: String? = null): List<Pair<String, String>> {
        val ordered = buildList {
            addAll(config.variations.map { it.id to it.name })
            config.variations.flatMap { it.values }.flatMap { it.targets.orEmpty() }.flatMap { it.properties }
                .forEach { if (none { axis -> axis.first == it.id }) add(it.id to it.id) }
        }
        val (trailing, rest) = ordered.partition { it.first == trailingAxisId }
        return rest + trailing
    }
    fun axisValues(config: ComponentConfig) = buildList {
        config.defaults.filter { it.value is ComponentConfig.Scalar.BooleanValue }.forEach {
            add(
                it.id to it.value.text(),
            )
        }
        config.variations.forEach { axis ->
            axis.values.forEach { value ->
                add(axis.id to value.name)
                value.targets.orEmpty().flatMap { it.properties }.forEach { add(it.id to it.value.text()) }
            }
        }
    }.distinct()
    fun propertyNames(
        config: ComponentConfig,
    ) = config.invariants.keys + config.variations.flatMap { it.values }.flatMap { it.properties.keys }
    fun propertyTypes(
        config: ComponentConfig,
    ): Map<String, Set<String>> = buildMap<String, MutableSet<String>> {
        fun add(
            name: String,
            p: ComponentConfig.Property,
        ) {
            getOrPut(name) { linkedSetOf() }.apply {
                add(p.type)
                addAll(p.states.mapNotNull { it.type })
            }
        }
        config.invariants.forEach(::add)
        config.variations.flatMap { it.values }.forEach { it.properties.forEach(::add) }
    }
    fun allProperties(
        config: ComponentConfig,
    ) = config.invariants.values +
        config.variations.flatMap { it.values }.flatMap { it.properties.values }
    fun underivable(
        config: ComponentConfig,
    ) = config.variations.any { axis ->
        axis.id != config.colorSchemeVariationId && axis.values.any { value ->
            value.authoredId?.let {
                val coordinates = value.targets.orEmpty().flatMap { target -> target.properties }
                    .map { property -> property.value.text() } + value.name
                it != coordinates.joinToString(".")
            } == true
        }
    }

    /** One row per state set: a repeated state set in the config is collapsed, the last one wins. */
    fun expand(p: ComponentConfig.Property, allowStateOnly: Boolean = false): List<Expanded> =
        expandAll(p, allowStateOnly).associateBy { it.states }.values.toList()

    private fun expandAll(
        p: ComponentConfig.Property,
        allowStateOnly: Boolean,
    ): List<Expanded> {
        val stateOnly = allowStateOnly && p.value == ComponentConfig.Scalar.Null &&
            p.alpha?.raw() == null && p.adjustment?.raw() == null && p.states.any { it.state.isNotEmpty() }
        return listOfNotNull(
            Expanded(
                p.value.raw(),
                tokenName(p.type, p.value),
                p.type,
                p.alpha?.raw(),
                p.adjustment?.raw(),
                emptyList(),
                0,
            ).takeUnless { stateOnly },
        ) +
            p.states.mapIndexedNotNull { index, state ->
                state.state.sorted().takeIf { it.isNotEmpty() }?.let {
                    Expanded(
                        state.value.raw(),
                        tokenName(state.type ?: p.type, state.value),
                        state.type ?: p.type,
                        state.alpha?.raw(),
                        null,
                        it,
                        index + if (stateOnly) 0 else 1,
                    )
                }
            }
    }
    private fun tokenName(
        type: String,
        value: ComponentConfig.Scalar,
    ) = (value as? ComponentConfig.Scalar.Text)?.value
        ?.takeIf { type in tokenTypes && it.isNotEmpty() }
    fun compatible(
        a: String,
        b: String,
    ) = a == b || (a in numericTypes && b in numericTypes) || (a in paintTypes && b in paintTypes)
    data class Expanded(
        val value: String?,
        val token: String?,
        val tokenType: String?,
        val alpha: String?,
        val adjustment: String?,
        val states: List<String>,
        val position: Int,
    )
    const val componentStyle = "component_style"
    val valueTypes =
        setOf(
            "color", "gradient", "typography", "shape", "shadow", "dimension", "float", "integer",
            "boolean", "icon", componentStyle, "value", EnumPropertyRules.TYPE,
        )
    val tokenTypes = setOf("color", "gradient", "typography", "shape", "shadow", "dimension")
    val numericTypes = setOf("integer", "float", "dimension", "value")
    val paintTypes = setOf("color", "gradient")

    fun ComponentConfig.Scalar.text() = raw() ?: "null"
    fun ComponentConfig.Scalar.raw(): String? = when (this) {
        is ComponentConfig.Scalar.Text -> value
        is ComponentConfig.Scalar.Number -> value
        is ComponentConfig.Scalar.BooleanValue -> value.toString()
        ComponentConfig.Scalar.Null -> null
        is ComponentConfig.Scalar.ArrayValue -> value.joinToString(prefix = "[", postfix = "]") { it.json() }
        is ComponentConfig.Scalar.ObjectValue -> value.entries.joinToString(prefix = "{", postfix = "}") {
            "${JsonPrimitive(it.key)}:${it.value.json()}"
        }
    }
    private fun ComponentConfig.Scalar.json() = if (this is ComponentConfig.Scalar.Text) {
        JsonPrimitive(
            value,
        ).toString()
    } else {
        raw().orEmpty()
    }
}
