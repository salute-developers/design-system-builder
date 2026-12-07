package com.dsbuilder.ds.themes.domain.sizetokens

import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.palette.PaletteReference
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Перевод значений токенов размеров в формат платформ и обратно.
 *
 * - радиус: `web` — `"<px/16>rem"`, `android` и `ios` — `{ kind: "round", cornerRadius }`;
 * - отступ: `web` — `"<px/16>rem"`, `android` и `ios` — `{ value }`;
 * - слой тени: `web` — `"<x>rem <y>rem <blur>rem <spread>rem <цвет>"`, `android` —
 *   `{ color, offsetX, offsetY, blurRadius, spreadRadius, fallbackElevation }`, `ios` — без `fallbackElevation`;
 *   цвет — `#RRGGBBAA` или ссылка на ступень палитры `[type.shade.step][opacity]` на всех платформах.
 *
 * Источник чтения в px — значение `web`.
 */
object SizePlatformValues {
    private val REM_PX = BigDecimal(16)
    private val LENGTH = Regex("""^([+-]?(?:\d+\.?\d*|\.\d+))(rem|px)?$""")
    private val HEX6 = Regex("^#[0-9A-Fa-f]{6}$")
    private val HEX8 = Regex("^#[0-9A-Fa-f]{8}$")
    private const val OPAQUE = "FF"
    private const val SHADOW_PARTS = 5
    private val NATIVE_FIELDS = listOf("offsetX", "offsetY", "blurRadius", "spreadRadius")

    /**
     * Значения всех платформ: `web` — из основного значения с `overridden: false`; `ios` и `android` — своё значение
     * из [SizeTokenValue] с `overridden: true` или построенное из веба с `overridden: false`.
     */
    fun write(
        kind: SizeTokenKind,
        value: SizeTokenValue,
        retainedAndroid: SizeStoredValue? = null,
    ): List<SizeWrittenValue> =
        ThemeTokenPlatform.entries.map { platform ->
            val native = NativePlatform.entries.firstOrNull { it.platform == platform }
            when (value) {
                is SizeTokenValue.Dimension -> {
                    val own = native?.let(value.platforms::get)
                    SizeWrittenValue(platform, dimension(kind, platform, own ?: value.valuePx), own != null)
                }
                is SizeTokenValue.Shadow -> {
                    val own = native?.let(value.platforms::get)
                    val retained = retainedAndroid?.takeIf { platform == ThemeTokenPlatform.ANDROID }
                    val layers = retained?.let { readShadow(platform, it.value) } ?: own ?: value.layers
                    SizeWrittenValue(
                        platform,
                        shadow(platform, layers, value.fallbackElevation),
                        retained?.overridden ?: (own != null),
                    )
                }
            }
        }

    /** Правка только Elevation сохраняет фактические слои и признаки всех платформ. */
    @Suppress("ReturnCount")
    fun elevationUpdate(
        value: SizeTokenValue,
        stored: Map<ThemeTokenPlatform, SizeStoredValue>,
    ): List<SizeWrittenValue>? {
        if (value !is SizeTokenValue.Shadow) return null
        val android = stored[ThemeTokenPlatform.ANDROID] ?: return null
        if (value.fallbackElevation == readFallbackElevation(android.value)) return null
        val web = readShadow(ThemeTokenPlatform.WEB, stored[ThemeTokenPlatform.WEB]?.value) ?: return null
        if (!sameLayers(value.layers, web)) return null
        val changedOverride = NativePlatform.entries.any { platform ->
            val current = stored[platform.platform]?.takeIf { it.overridden }
                ?.let { readShadow(platform.platform, it.value) }
            val next = value.platforms[platform]
            if (current == null || next == null) current != next else !sameLayers(current, next)
        }
        if (changedOverride) return null
        val layers = readShadow(ThemeTokenPlatform.ANDROID, android.value) ?: return null
        return listOf(
            SizeWrittenValue(
                ThemeTokenPlatform.ANDROID,
                shadow(ThemeTokenPlatform.ANDROID, layers, value.fallbackElevation),
                android.overridden,
            ),
        )
    }

    /** Значение радиуса или отступа [px] в формате платформы [platform]. */
    fun dimension(kind: SizeTokenKind, platform: ThemeTokenPlatform, px: Int): JsonElement = when {
        platform == ThemeTokenPlatform.WEB -> buildJsonArray { add(JsonPrimitive(rem(px))) }
        kind == SizeTokenKind.RADIUS -> buildJsonArray {
            add(
                buildJsonObject {
                    put("kind", "round")
                    put("cornerRadius", px)
                },
            )
        }
        else -> buildJsonArray { add(buildJsonObject { put("value", px) }) }
    }

    /** Слои тени [layers] в формате платформы [platform]; [fallbackElevation] пишется только на Android. */
    fun shadow(platform: ThemeTokenPlatform, layers: List<ShadowLayer>, fallbackElevation: Int): JsonElement =
        buildJsonArray {
            layers.forEachIndexed { index, layer ->
                val color = normalizedColor(layer.color)
                when (platform) {
                    ThemeTokenPlatform.WEB -> add(
                        JsonPrimitive(
                            listOf(layer.offsetX, layer.offsetY, layer.blur, layer.spread).joinToString(" ") {
                                rem(it)
                            } + " $color",
                        ),
                    )
                    else -> add(
                        buildJsonObject {
                            put("color", color)
                            put("offsetX", layer.offsetX)
                            put("offsetY", layer.offsetY)
                            put("blurRadius", layer.blur)
                            put("spreadRadius", layer.spread)
                            if (platform == ThemeTokenPlatform.ANDROID) {
                                put("fallbackElevation", if (index == 0) fallbackElevation else 0)
                            }
                        },
                    )
                }
            }
        }

    /** Число `rem` без лишних нулей: 12 px → `0.75rem`, 0 px → `0rem`, 20 px → `1.25rem`. */
    fun rem(px: Int): String = BigDecimal(px).divide(REM_PX).stripTrailingZeros().toPlainString() + "rem"

    /**
     * Цвет `#RRGGBBAA` в верхнем регистре; `#RRGGBB` получает непрозрачность `FF`. Ссылка на ступень палитры
     * приводится к форме клиента (`[general.gray.900][0.16]`, прозрачность 1 опускается).
     */
    fun normalizedColor(color: String): String {
        val text = color.trim()
        return when {
            HEX6.matches(text) -> "${text.uppercase()}$OPAQUE"
            HEX8.matches(text) -> text.uppercase()
            else -> PaletteReference.parse(text)?.format() ?: text
        }
    }

    /** Ссылка на ступень палитры в цвете слоя или `null`, если цвет — HEX. */
    fun colorReference(color: String): PaletteReference? = PaletteReference.parse(color)

    /** Радиус или отступ в px из значения платформы [platform] или `null`, если значение не читается. */
    fun readDimension(platform: ThemeTokenPlatform, value: JsonElement?): Int? {
        val item = (value as? JsonArray)?.firstOrNull() ?: value
        return when {
            item == null -> null
            platform == ThemeTokenPlatform.WEB -> (item as? JsonPrimitive)?.content?.let(::lengthPx)
            item is JsonObject -> (item["cornerRadius"] ?: item["value"])?.let(::number)
            else -> number(item)
        }
    }

    /** Слои тени в px из значения платформы [platform] или `null`, если значение не читается. */
    fun readShadow(platform: ThemeTokenPlatform, value: JsonElement?): List<ShadowLayer>? {
        val items = value as? JsonArray ?: return null
        val layers = items.map { item ->
            if (platform == ThemeTokenPlatform.WEB) {
                (item as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.let(::cssLayer)
            } else {
                (item as? JsonObject)?.let(::nativeLayer)
            }
        }
        return layers.takeIf { all -> all.all { it != null } }?.filterNotNull()
    }

    /** Запасная высота из первого слоя значения Android; без неё `0`. */
    fun readFallbackElevation(value: JsonElement?): Int =
        ((value as? JsonArray)?.firstOrNull() as? JsonObject)?.get("fallbackElevation")?.let(::number) ?: 0

    /** Совпадают ли слои с точностью до регистра и непрозрачности цвета. */
    fun sameLayers(left: List<ShadowLayer>, right: List<ShadowLayer>): Boolean = normalized(left) == normalized(right)

    private fun normalized(layers: List<ShadowLayer>) =
        layers.map { it.copy(color = normalizedColor(it.color), colorRef = null) }

    private fun cssLayer(css: String): ShadowLayer? {
        val parts = css.trim().split(Regex("\\s+"))
        if (parts.size != SHADOW_PARTS) return null
        val numbers = parts.take(SHADOW_PARTS - 1).map { lengthPx(it) ?: return null }
        return layer(numbers, parts.last())
    }

    private fun nativeLayer(item: JsonObject): ShadowLayer? {
        val numbers = NATIVE_FIELDS.map { field -> item[field]?.let(::number) }
        val color = (item["color"] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
        if (color == null || numbers.any { it == null }) return null
        return layer(numbers.filterNotNull(), color)
    }

    /** Слой из чисел в порядке `offsetX`, `offsetY`, `blur`, `spread` и цвета. */
    internal fun layer(numbers: List<Int>, color: String): ShadowLayer =
        ShadowLayer(offsetX = numbers[0], offsetY = numbers[1], blur = numbers[2], spread = numbers[3], color = color)

    private fun lengthPx(text: String): Int? {
        val match = LENGTH.matchEntire(text.trim()) ?: return null
        val amount = match.groupValues[1].toBigDecimal()
        val px = if (match.groupValues[2] == "px") amount else amount.multiply(REM_PX)
        return px.setScale(0, RoundingMode.HALF_UP).toInt()
    }

    private fun number(element: JsonElement): Int? =
        (element as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.content?.toBigDecimalOrNull()
            ?.setScale(0, RoundingMode.HALF_UP)?.toInt()
}
