package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.application.JournalValuePresenter
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.domain.JournalValueField
import com.dsbuilder.ds.core.domain.JournalValuePresentation
import com.dsbuilder.ds.core.domain.jsonArrayStructureChanged
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.colortokens.ColorValueShape
import com.dsbuilder.ds.themes.domain.colortokens.StopColor
import com.dsbuilder.ds.themes.domain.colortokens.WebGradientGrammar
import com.dsbuilder.ds.themes.domain.colortokens.WebGradientLayer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.Key
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/** Представляет цвет и параметры градиента в тех же единицах и полях, что и редактор. */
class ColorJournalValuePresenter : JournalValuePresenter {
    override fun present(
        tokenType: String?,
        previous: JsonObject?,
        current: JsonObject?,
    ): JournalValuePresentation? {
        if (tokenType !in setOf("color", "gradient") || previous == null || current == null) return null
        val composite = listOf(previous, current).mapNotNull { decoded(it["value"]) as? JsonArray }
            .any { it.size > 1 }
        if (composite) return JournalValuePresentation(null)
        return readChange(previous, current)?.let { change ->
            val (platform, before, after) = change
            val structural = before.kind != after.kind || before.index != after.index ||
                before.fields.keys != after.fields.keys || before.stopArrays.zip(after.stopArrays).any {
                    jsonArrayStructureChanged(it.first, it.second)
                }
            val labels = after.fields.keys.filter { before.fields[it] != after.fields[it] }
            if (structural || labels.isEmpty()) {
                JournalValuePresentation(null)
            } else {
                JournalValuePresentation(valueFields(labels, before, after, platform, previous, current))
            }
        }
    }

    private fun readChange(previous: JsonObject, current: JsonObject): PaintChange? {
        val platform = current["platform"]?.jsonPrimitive?.content
            ?.let { raw -> ThemeTokenPlatform.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } }
            ?: return null
        val before = read(storedValue(previous), platform) ?: return null
        return read(storedValue(current), platform)?.let { PaintChange(platform, before, it) }
    }

    private fun valueFields(
        labels: List<String>,
        before: Paint,
        after: Paint,
        platform: ThemeTokenPlatform,
        previous: JsonObject,
        current: JsonObject,
    ): List<JournalValueField> = labels.map { label ->
        val paths = if (after.kind == "color") {
            if (previous["palette_id"] != current["palette_id"]) emptySet() else setOf("/value")
        } else if (platform == ThemeTokenPlatform.WEB) {
            if (labels.size == 1) setOf("/value/${after.index}") else emptySet()
        } else {
            nativePaths(label, after.index, previous["value"], current["value"])
        }
        JournalValueField("/value/$label", label, before.fields[label], after.fields[label], paths)
    }

    private fun storedValue(state: JsonObject): JsonElement? {
        val id = (state["palette_id"] as? JsonPrimitive)?.content
            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return state["value"]
        val transaction = TransactionManager.current()
        val cache = transaction.getUserData(PALETTE_REFERENCES) ?: mutableMapOf<UUID, String?>().also {
            transaction.putUserData(PALETTE_REFERENCES, it)
        }
        val reference = cache.getOrPut(id) {
            BatchJdbc().read("SELECT type, shade, saturation FROM palette WHERE id=?", id) {
                "[${it.getString(1)}.${it.getString(2)}.${it.getInt(3)}]"
            }.singleOrNull()
        }
        return reference?.let(::JsonPrimitive) ?: state["value"]
    }

    private fun read(raw: JsonElement?, platform: ThemeTokenPlatform): Paint? {
        val value = decoded(raw) ?: return null
        ColorValueShape.solidColor(platform, value)?.let {
            return Paint("color", 0, linkedMapOf("Цвет" to JsonPrimitive(it)))
        }
        return if (platform == ThemeTokenPlatform.WEB) readWeb(value) else readNative(value, platform)
    }

    private fun readWeb(value: JsonElement): Paint? {
        val layers = value as? JsonArray ?: JsonArray(listOf(value))
        val indexed = layers.withIndex().firstNotNullOfOrNull { (index, layer) ->
            (layer as? JsonPrimitive)?.content?.let(WebGradientGrammar::parse)?.let { index to it }
        } ?: return null
        val (index, layer) = indexed
        val fields = linkedMapOf<String, JsonElement>()
        val kind = when (layer) {
            is WebGradientLayer.Linear -> {
                fields["Угол"] = text(layer.angle, "°")
                "linear"
            }
            is WebGradientLayer.Radial -> {
                fields["Центр"] = center(layer.centerX, layer.centerY)
                fields["Радиус"] = text(layer.radius, "%")
                "radial"
            }
            is WebGradientLayer.Conic -> {
                fields["Центр"] = center(layer.centerX, layer.centerY)
                fields["Начальный угол"] = text(layer.from, "°")
                "angular"
            }
        }
        layer.stops.forEachIndexed { stopIndex, stop ->
            val color = when (val color = stop.color) {
                is StopColor.Hex -> color.value
                is StopColor.Ref -> color.reference.format()
            }
            fields["Стоп ${stopIndex + 1} · цвет"] = JsonPrimitive(color)
            fields["Стоп ${stopIndex + 1} · позиция"] = text(stop.position, "%")
        }
        return Paint(kind, index, fields)
    }

    private fun readNative(value: JsonElement, platform: ThemeTokenPlatform): Paint? {
        if (ColorValueShape.kind(platform, value) == null) return null
        val layers = value as JsonArray
        val indexed = layers.withIndex().firstOrNull { (_, layer) ->
            (layer as? JsonObject)?.get("kind")?.jsonPrimitive?.content in setOf("linear", "radial", "angular")
        } ?: return null
        val layer = indexed.value as JsonObject
        val kind = layer.getValue("kind").jsonPrimitive.content
        val fields = linkedMapOf<String, JsonElement>()
        when (kind) {
            "linear" -> fields["Угол"] = text(number(layer, "angle"), "°")
            "radial" -> {
                fields["Центр"] = center(number(layer, "centerX") * 100, number(layer, "centerY") * 100)
                val radius = if (platform == ThemeTokenPlatform.IOS) "endRadius" else "radius"
                fields["Радиус"] = text(number(layer, radius) * 100, "%")
            }
            "angular" -> {
                fields["Центр"] = center(number(layer, "centerX") * 100, number(layer, "centerY") * 100)
                fields["Начальный угол"] = text((layer["startAngle"] as? JsonPrimitive)?.doubleOrNull ?: 0.0, "°")
            }
        }
        val colors = layer.getValue("colors") as JsonArray
        val locations = layer.getValue("locations") as JsonArray
        colors.forEachIndexed { index, color ->
            fields["Стоп ${index + 1} · цвет"] = color
            fields["Стоп ${index + 1} · позиция"] = text(locations[index].jsonPrimitive.doubleOrNull!! * 100, "%")
        }
        return Paint(kind, indexed.index, fields, listOf(colors, locations))
    }

    private fun nativePaths(label: String, index: Int, before: JsonElement?, after: JsonElement?): Set<String> {
        val fields = NATIVE_FIELDS[label] ?: return stopPath(label, index)
        val previous = (decoded(before) as? JsonArray)?.getOrNull(index) as? JsonObject
        val current = (decoded(after) as? JsonArray)?.getOrNull(index) as? JsonObject
        return fields.filter { previous?.get(it) != current?.get(it) }
            .mapTo(linkedSetOf()) { "/value/$index/$it" }
    }

    private fun stopPath(label: String, index: Int): Set<String> {
        val match = Regex("Стоп (\\d+) · (цвет|позиция)").matchEntire(label) ?: return emptySet()
        val field = if (match.groupValues[2] == "цвет") "colors" else "locations"
        return setOf("/value/$index/$field/${match.groupValues[1].toInt() - 1}")
    }

    private fun decoded(value: JsonElement?): JsonElement? {
        val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return value
        return if (text.startsWith('[') || text.startsWith('{')) {
            runCatching { Json.parseToJsonElement(text) }.getOrDefault(value)
        } else {
            value
        }
    }

    private fun number(value: JsonObject, key: String) = requireNotNull(value[key]?.jsonPrimitive?.doubleOrNull)

    private fun text(number: Double, unit: String) =
        JsonPrimitive(
            BigDecimal.valueOf(number).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + unit,
        )

    private fun center(x: Double, y: Double) = JsonPrimitive("${text(x, "%").content} · ${text(y, "%").content}")

    private data class PaintChange(val platform: ThemeTokenPlatform, val before: Paint, val after: Paint)

    private data class Paint(
        val kind: String,
        val index: Int,
        val fields: Map<String, JsonElement>,
        val stopArrays: List<JsonArray> = emptyList(),
    )

    private companion object {
        val PALETTE_REFERENCES = Key<MutableMap<UUID, String?>>()
        val NATIVE_FIELDS = mapOf(
            "Угол" to listOf("angle"),
            "Центр" to listOf("centerX", "centerY"),
            "Радиус" to listOf("radius", "endRadius", "startRadius"),
            "Начальный угол" to listOf("startAngle", "endAngle"),
        )
    }
}
