package com.dsbuilder.frontend.feature.theme.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Растяжка палитры: слот `type.shade` и цвета ступеней.
 *
 * @property steps цвет по номеру ступени.
 */
internal data class PaletteRamp(
    val type: String,
    val shade: String,
    val steps: Map<Int, String>,
)

/**
 * Группа палитры темы из ответа `GET …/tenants/{tenantId}/palette`.
 *
 * @property systemKey ключ системной группы (`neutral`, `accent`, …); у пользовательской — `null`.
 * @property ramps растяжки, которые есть в группе; их слоты всегда есть в шаблоне темы.
 */
internal data class TenantPaletteGroup(
    val systemKey: String?,
    val label: String,
    val ramps: List<PaletteRamp>,
)

/**
 * Палитра темы: группы и копия шаблона темы.
 */
internal data class TenantPalette(
    val groups: List<TenantPaletteGroup>,
    val template: List<PaletteRamp>,
)

/**
 * Содержимое `.sdds/palette/colors.json`: группы в порядке записи, в каждой — растяжки по `shade`.
 */
internal data class PaletteColors(
    val groups: List<PaletteColorsGroup>,
)

/** Группа `colors.json` с ключом и полным набором растяжек. */
internal data class PaletteColorsGroup(
    val key: String,
    val ramps: List<PaletteRamp>,
)

/** Результат сборки [PaletteColors]. */
internal sealed interface PaletteColorsBuildResult {
    data class Built(val colors: PaletteColors) : PaletteColorsBuildResult

    data class Failed(val message: String) : PaletteColorsBuildResult
}

/**
 * Собирает объект групп для `colors.json`.
 *
 * Базовая палитра — одна группа `base`. Палитра темы — все её группы; в каждой все растяжки шаблона темы, а
 * растяжки группы со своими значениями ступеней перекрывают шаблон. По этому же правилу сервер раскрывает ссылку
 * `[type.shade.step]` токена группы, поэтому цвет `<группа>.<shade>.<step>` совпадает с цветом такого токена.
 */
internal object PaletteColorsBuilder {
    const val BASE_GROUP: String = "base"

    /** Ключи, которые в объектном литерале JS меняют прототип или служебные свойства, а не добавляют ключ. */
    private val RESERVED_KEYS = setOf("__proto__", "constructor", "prototype")

    fun fromBase(items: List<PaletteItem>): PaletteColorsBuildResult {
        val ramps = linkedMapOf<Pair<String, String>, MutableMap<Int, String>>()
        for (item in items) {
            ramps.getOrPut(item.type to item.shade) { mutableMapOf() }[item.saturation] = item.value
        }
        return build(
            listOf(
                BASE_GROUP to ramps.map { (slot, steps) -> PaletteRamp(slot.first, slot.second, steps) },
            ),
        )
    }

    fun fromTenant(palette: TenantPalette): PaletteColorsBuildResult =
        build(
            palette.groups.map { group ->
                val key = group.systemKey ?: group.label
                val own = group.ramps.associateBy { it.type to it.shade }
                key to palette.template.map { templateRamp ->
                    val groupRamp = own[templateRamp.type to templateRamp.shade]
                    templateRamp.copy(steps = templateRamp.steps + groupRamp?.steps.orEmpty())
                }
            },
        )

    private fun build(groups: List<Pair<String, List<PaletteRamp>>>): PaletteColorsBuildResult {
        validate(groups)?.let { return PaletteColorsBuildResult.Failed(it) }
        return PaletteColorsBuildResult.Built(
            PaletteColors(
                groups.map { (key, ramps) ->
                    PaletteColorsGroup(key, ramps.map { it.copy(steps = it.steps.toSortedMapDescending()) })
                },
            ),
        )
    }

    @Suppress("ReturnCount")
    private fun validate(groups: List<Pair<String, List<PaletteRamp>>>): String? {
        val keys = groups.map { it.first }
        keys.firstOrNull { it in RESERVED_KEYS }?.let {
            return "Error: Palette group `$it` cannot be a key of colors.json."
        }
        keys.groupBy { it }.entries.firstOrNull { it.value.size > 1 }?.let {
            return "Error: Palette groups share the key `${it.key}`; rename the custom group."
        }
        for ((_, ramps) in groups) {
            ramps.firstOrNull { it.shade in RESERVED_KEYS }?.let {
                return "Error: Palette ramp `${it.type}.${it.shade}` cannot be a key of colors.json."
            }
            ramps.groupBy { it.shade }.entries.firstOrNull { it.value.size > 1 }?.let { (shade, same) ->
                val names = same.joinToString { "`${it.type}.${it.shade}`" }
                return "Error: Palette ramps $names share the key `$shade`."
            }
        }
        return null
    }

    private fun Map<Int, String>.toSortedMapDescending(): Map<Int, String> =
        entries.sortedByDescending { it.key }.associate { it.key to it.value }
}

/** JSON `colors.json`: `{ группа: { shade: { "ступень": цвет } } }` в порядке [PaletteColors]. */
internal fun PaletteColors.toJson(): JsonObject = JsonObject(
    groups.associate { group ->
        group.key to JsonObject(
            group.ramps.associate { ramp ->
                ramp.shade to JsonObject(
                    ramp.steps.entries.associate { (step, value) -> step.toString() to JsonPrimitive(value) },
                )
            },
        )
    },
)

/**
 * Находит тему палитры по значению `--tenant` или `palette.tenant`: по `id`, затем по имени, затем по alias
 * из локального конфига.
 *
 * @param aliases alias темы → её `id`.
 */
internal object PaletteTenantSelector {
    fun select(value: String, tenants: List<Tenant>, aliases: Map<String, String>): Tenant? =
        tenants.firstOrNull { it.id == value }
            ?: tenants.firstOrNull { it.name == value }
            ?: aliases[value]?.let { id -> tenants.firstOrNull { it.id == id } }
}
