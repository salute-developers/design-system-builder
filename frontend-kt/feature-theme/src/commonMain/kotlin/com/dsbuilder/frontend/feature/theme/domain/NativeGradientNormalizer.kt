package com.dsbuilder.frontend.feature.theme.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Платформа слоёв нативного градиента. */
enum class NativeGradientPlatform {
    /** Слои iOS: `radial` со `startRadius` и `endRadius`. */
    IOS,

    /** Слои Android: `radial` с `radius` от 0 до 1. */
    ANDROID,
}

/** Стоп для нормализации: цвет `#RRGGBB`/`#RRGGBBAA` (или нераскрытая ссылка) и позиция-доля. */
data class NormalizedStop(
    /** Цвет стопа как записан. */
    val color: String,
    /** Позиция стопа: доля градиентной линии, 0 — начало, 1 — конец. */
    val position: Double,
)

/**
 * Приводит стопы градиента к 0..1 без изменения видимой части по правилам CSS. Хранимые значения могут содержать
 * позиции за краем, как их даёт Figma, а генераторы plasma-ios и plasma-android и превью принимают только 0..1.
 * `linear` и `angular` обрезаются по краям с цветом исходного градиента на границе; у `radial` радиус растягивается до
 * дальнего стопа (на Android не больше 1, на iOS — пока конечный радиус не меньше 0; радиус Android больше 1
 * приводится к 1). Углы `angular` iOS и угол `linear` вне −360…360 сдвигаются на целые обороты. Цвет на границе — смесь соседних стопов
 * в sRGB с предварительно умноженной прозрачностью, как в CSS.
 */
object NativeGradientNormalizer {
    private const val KIND = "kind"
    private const val LOCATIONS = "locations"
    private const val COLORS = "colors"
    private const val START_RADIUS = "startRadius"
    private const val END_RADIUS = "endRadius"
    private const val RADIUS = "radius"
    private const val START_ANGLE = "startAngle"
    private const val END_ANGLE = "endAngle"
    private const val ANGLE = "angle"
    private const val TURN = 360.0
    private const val PRECISION = 1_000_000.0
    private const val HALF = 0.5
    private const val CHANNEL_MAX = 255.0
    private val GRADIENT_KINDS = setOf("linear", "radial", "angular")
    private val ANGLES = listOf(START_ANGLE, END_ANGLE, ANGLE)
    private val HEX = Regex("""^#([0-9A-Fa-f]{3,4}|[0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$""")

    /**
     * Значение платформы [platform] с нормализованными слоями. Слой без выхода за 0..1, слой `color`, слой неизвестной
     * формы и значение, которое не массив, возвращаются без изменений.
     */
    fun normalize(platform: NativeGradientPlatform, value: JsonElement): JsonElement =
        (value as? JsonArray)?.let { layers -> JsonArray(layers.map { normalizeLayer(platform, it) }) } ?: value

    /**
     * Углы первого слоя значения [value] вне −360…360 или `null`, если таких слоёв нет. Генераторы plasma такие углы не
     * принимают; после [normalize] они остаются, только если их нельзя сдвинуть на целые обороты (сдвиг концов дуги по
     * отдельности меняет её длину) или слой не нормализуется.
     */
    fun outOfRangeAngles(value: JsonElement): List<Double>? =
        (value as? JsonArray)?.firstNotNullOfOrNull { layer ->
            anglesOf(layer as? JsonObject).takeIf { angles -> angles.any { abs(it) > TURN } }
        }

    /**
     * Стопы, обрезанные по 0..1 с цветом исходного градиента на границе. Стопы внутри 0..1 сохраняются как записаны;
     * если все стопы за одним краем, результат — два стопа в 0 и 1 с цветом ближайшего к видимой части стопа.
     */
    fun clipStops(stops: List<NormalizedStop>): List<NormalizedStop> {
        if (stops.isEmpty() || stops.all { it.position in 0.0..1.0 }) return stops
        val result = buildList {
            if (stops.first().position < 0.0 && stops.none { it.position == 0.0 }) {
                add(NormalizedStop(colorAt(stops, 0.0), 0.0))
            }
            addAll(stops.filter { it.position in 0.0..1.0 })
            if (stops.last().position > 1.0 && stops.none { it.position == 1.0 }) {
                add(NormalizedStop(colorAt(stops, 1.0), 1.0))
            }
        }
        return result.singleOrNull()?.let { listOf(NormalizedStop(it.color, 0.0), NormalizedStop(it.color, 1.0)) }
            ?: result
    }

    private fun normalizeLayer(platform: NativeGradientPlatform, layer: JsonElement): JsonElement {
        val obj = layer as? JsonObject
        val stops = obj?.takeIf { (it[KIND] as? JsonPrimitive)?.content in GRADIENT_KINDS }?.let(::stopsOf)
        val inRange = stops.orEmpty().all { it.position in 0.0..1.0 } && !oversizedRadius(platform, obj) &&
            angleShift(anglesOf(obj)) == 0.0
        // Стопы есть только у объекта: при `stops != null` и `obj` не `null`.
        return if (stops == null || inRange) layer else rewrite(platform, obj!!, stops)
    }

    /**
     * Радиус Android больше 1 генератор plasma-android не принимает: такой слой тоже приводится. Поле `radius` есть
     * только у `radial`.
     */
    private fun oversizedRadius(platform: NativeGradientPlatform, layer: JsonObject?): Boolean =
        platform == NativeGradientPlatform.ANDROID && (layer?.number(RADIUS) ?: 0.0) > 1.0

    /** Углы слоя: `startAngle` и `endAngle` у `angular` iOS, `angle` у `linear`. */
    private fun anglesOf(layer: JsonObject?): List<Double> = ANGLES.mapNotNull { layer?.number(it) }

    /**
     * Сдвиг углов [angles] на целые обороты, после которого все они в −360…360 (генераторы plasma-ios и plasma-android
     * принимают только их); 0 — сдвиг не нужен, углов нет или дуга в диапазон не помещается.
     */
    private fun angleShift(angles: List<Double>): Double {
        val low = angles.minOrNull() ?: 0.0
        val high = angles.maxOrNull() ?: 0.0
        val turns = { overflow: Double -> ceil(overflow.coerceAtLeast(0.0) / TURN) * TURN }
        val shift = turns(-TURN - low) - turns(high - TURN)
        return shift.takeIf { low + it >= -TURN && high + it <= TURN } ?: 0.0
    }

    private fun rewrite(platform: NativeGradientPlatform, layer: JsonObject, stops: List<NormalizedStop>): JsonObject {
        val fields = layer.toMutableMap()
        val shift = angleShift(anglesOf(layer))
        ANGLES.filter { shift != 0.0 && layer.number(it) != null }.forEach { angle ->
            fields[angle] = JsonPrimitive(round(layer.number(angle)!! + shift))
        }
        val divisor = radialDivisor(platform, fields, stops.last().position)
        val clipped = clipStops(stops.map { it.copy(position = it.position / divisor) })
        fields[COLORS] = JsonArray(clipped.map { JsonPrimitive(it.color) })
        fields[LOCATIONS] = JsonArray(clipped.map { JsonPrimitive(round(it.position)) })
        return JsonObject(fields)
    }

    /**
     * Делитель позиций `radial` (у других видов — 1) и растянутый радиус в [fields]. iOS: конечный радиус растёт до
     * дальнего стопа [farthest], `endRadius' = s + d · (e − s)` с `d = m`, а у сужающегося (`s > e`) — не дальше
     * нуля: `d = min(m, s / (s − e))`, стопы за ним обрезаются. Android: генератор plasma-android принимает радиус
     * только от 0 до 1, поэтому радиус растёт не больше чем до 1, а стопы за ним обрезаются: делитель —
     * `min(max(m, 1), 1 / radius)`. Слой без своих полей радиуса не растягивается.
     */
    private fun radialDivisor(
        platform: NativeGradientPlatform,
        fields: MutableMap<String, JsonElement>,
        farthest: Double,
    ): Double {
        val reach = max(farthest, 1.0)
        val start = fields.number(START_RADIUS) ?: 0.0
        val field = if (platform == NativeGradientPlatform.IOS) END_RADIUS else RADIUS
        val radius = fields.number(field)?.takeIf { fields[KIND] == JsonPrimitive("radial") } ?: return 1.0
        // Предел делителя: у iOS — точка, где сужающийся радиус доходит до 0, у Android — радиус 1.
        val limit = if (platform == NativeGradientPlatform.IOS) start / (start - radius) else 1.0 / radius
        val divisor = min(reach, limit.takeIf { it > 0.0 } ?: Double.POSITIVE_INFINITY)
        fields[field] = JsonPrimitive(round(start + divisor * (radius - start)))
        return divisor
    }

    @Suppress("ReturnCount")
    private fun stopsOf(layer: JsonObject): List<NormalizedStop>? {
        val locations = (layer[LOCATIONS] as? JsonArray)?.map { (it as? JsonPrimitive)?.doubleOrNull ?: return null }
            ?: return null
        val colors = (layer[COLORS] as? JsonArray)?.map {
            (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: return null
        } ?: return null
        if (locations.size != colors.size || locations.size < 2) return null
        if (locations.zipWithNext().any { (a, b) -> a > b }) return null
        return colors.zip(locations) { color, position -> NormalizedStop(color, position) }
    }

    private fun colorAt(stops: List<NormalizedStop>, at: Double): String = when {
        at <= stops.first().position -> stops.first().color
        at >= stops.last().position -> stops.last().color
        else -> {
            val index = stops.indexOfLast { it.position <= at }
            // Граница 0 или 1 не совпадает ни с одним стопом: иначе clipStops не добавляет граничный стоп.
            val left = stops[index]
            val right = stops[index + 1]
            mix(left.color, right.color, (at - left.position) / (right.position - left.position))
        }
    }

    private fun mix(from: String, to: String, fraction: Double): String {
        // Нераскрытая ссылка не смешивается: берётся цвет ближайшего стопа.
        val (a, b) = rgba(from)?.let { a -> rgba(to)?.let { b -> a to b } } ?: return if (fraction <= HALF) from else to
        val alpha = a[3] + (b[3] - a[3]) * fraction
        // При нулевой альфе числители тоже нули: результат — `#00000000`.
        val divisor = alpha.coerceAtLeast(Double.MIN_VALUE)
        val channels = (0..2).map { i -> (a[i] * a[3] + (b[i] * b[3] - a[i] * a[3]) * fraction) / divisor }
        return "#" + (channels + alpha * CHANNEL_MAX).joinToString("") { hex(it) }
    }

    /** Каналы `#RGB`, `#RGBA`, `#RRGGBB` или `#RRGGBBAA` (альфа — доля, по умолчанию 1); не HEX — `null`. */
    private fun rgba(color: String): List<Double>? = color.takeIf(HEX::matches)?.drop(1)?.let { digits ->
        // У короткой записи канал — одна цифра, у длинной — две: (3, 4) → 1, (6, 8) → 2.
        val width = (digits.length + 2) / 4
        val bytes = (digits.chunked(width).map { it.repeat(2 / width).toInt(16).toDouble() } + CHANNEL_MAX).take(4)
        bytes.take(3) + bytes[3] / CHANNEL_MAX
    }

    private fun hex(value: Double): String {
        val byte = value.roundToInt().coerceIn(0, CHANNEL_MAX.toInt())
        return byte.toString(16).uppercase().padStart(2, '0')
    }

    private fun round(value: Double): Double = (value * PRECISION).roundToLong() / PRECISION

    private fun Map<String, JsonElement>.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
}
