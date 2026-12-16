package com.dsbuilder.ds.themes.domain.typography

import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

/**
 * Свои значения iOS и Android. Значения платформ строятся из веба, поэтому поле платформы считается своим, если его
 * значение отличается от значения веба: отдельного признака в данных нет, а правка веба такие поля не перезаписывает.
 */
object TypographyOverrides {
    /** Платформы, которые могут переопределять значения веба. */
    val PLATFORMS = listOf(ThemeTokenPlatform.IOS, ThemeTokenPlatform.ANDROID)

    private const val EPSILON = 1e-6

    /** Поля платформы [platform] токена, значения которых отличаются от веба. */
    fun differing(values: Map<ThemeTokenPlatform, JsonElement>, platform: ThemeTokenPlatform): Set<TypographyField> {
        val web = values[ThemeTokenPlatform.WEB] ?: return emptySet()
        val own = values[platform] ?: return emptySet()
        val webFields = TypographyPlatformValues.fields(ThemeTokenPlatform.WEB, web)
        val ownFields = TypographyPlatformValues.fields(platform, own)
        return TypographyField.entries.filterTo(mutableSetOf()) { field ->
            val a = webFields.of(field)
            val b = ownFields.of(field)
            a != null && b != null && abs(a - b) > EPSILON
        }
    }

    /** Семейство шрифта платформы, отличающееся от Web; `null`, если отдельного семейства нет. */
    fun fontFamily(values: Map<ThemeTokenPlatform, JsonElement>, platform: ThemeTokenPlatform): String? {
        val web = TypographyPlatformValues.fontFamily(values[ThemeTokenPlatform.WEB])
        return TypographyPlatformValues.fontFamily(values[platform])?.takeIf { it != web }
    }

    /** Свои значения платформ у стиля из токенов начертаний [members]; общие поля — у первого начертания. */
    fun of(members: List<StoredTypographyToken>): Map<ThemeTokenPlatform, TypographyPlatformOverride> {
        val ordered = members.sortedBy { it.name.variant.ordinal }
        val base = ordered.firstOrNull() ?: return emptyMap()
        return PLATFORMS.associateWith { platform ->
            val overrides = ordered.associate { token ->
                token.name.variant to differing(token.values, platform)
            }
            val fields = ordered.mapNotNull { token ->
                token.values[platform]?.let { token.name.variant to TypographyPlatformValues.fields(platform, it) }
            }.toMap()
            val variant = base.name.variant
            val baseFields = fields[variant]
            val differing = overrides.getValue(variant)
            TypographyPlatformOverride(
                fontFamily = fontFamily(base.values, platform),
                sizePx = baseFields?.sizePx.takeIf { TypographyField.SIZE in differing },
                sizes = fields.mapNotNull { (id, value) ->
                    value.sizePx?.takeIf { TypographyField.SIZE in overrides.getValue(id) }?.let { id to it }
                }.toMap(),
                lineHeightPx = baseFields?.lineHeightPx.takeIf { TypographyField.LINE_HEIGHT in differing },
                letterSpacingEm = baseFields?.letterSpacingEm.takeIf { TypographyField.LETTER_SPACING in differing },
                weights = fields.mapNotNull { (id, value) ->
                    value.weight?.takeIf { TypographyField.WEIGHT in overrides.getValue(id) }?.let { id to it }
                }.toMap(),
            )
        }.filterValues { !it.isEmpty }
    }
}
