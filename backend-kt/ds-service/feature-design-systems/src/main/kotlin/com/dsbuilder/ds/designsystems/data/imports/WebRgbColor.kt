package com.dsbuilder.ds.designsystems.data.imports

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/**
 * Переводит web-цвета `rgb(r, g, b)` и `rgba(r, g, b, a)` в HEX: архивы тем из Figma пишут так сплошной слой и цвета
 * стопов, а модель цвета принимает только HEX и ссылку на палитру. Каналы — 0–255, прозрачность — 0–1, аргументы через
 * запятую (`rgb` и `rgba` — синонимы, как в CSS); цвет вне диапазона или в другой записи остаётся как есть, его отклонит
 * проверка значения.
 */
internal object WebRgbColor {
    private const val CHANNEL_MAX = 255
    private const val NUMBER = """\s*([\d.]+)\s*"""
    private val RGB = Regex("""rgba?\($NUMBER,$NUMBER,$NUMBER(?:,$NUMBER)?\)""")

    /** Значение [value] с цветами `rgb()`/`rgba()`, переведёнными в HEX. */
    fun toHex(value: JsonElement): JsonElement = when (value) {
        is JsonArray -> JsonArray(value.map(::toHex))
        is JsonPrimitive -> if (value.isString) JsonPrimitive(RGB.replace(value.content, ::hex)) else value
        else -> value
    }

    private fun hex(match: MatchResult): String {
        val numbers = match.groupValues.drop(1).map { it.ifEmpty { "1" }.toDoubleOrNull() }
        val channels = numbers.take(3).map { it?.takeIf { c -> c <= CHANNEL_MAX }?.roundToInt() }
        val alpha = numbers[3]?.takeIf { it <= 1.0 }?.let { (it * CHANNEL_MAX).roundToInt() }
        if (channels.any { it == null } || alpha == null) return match.value
        val bytes = channels.filterNotNull() + listOf(alpha).filter { it < CHANNEL_MAX }
        return "#" + bytes.joinToString("") { it.toString(16).uppercase().padStart(2, '0') }
    }
}
