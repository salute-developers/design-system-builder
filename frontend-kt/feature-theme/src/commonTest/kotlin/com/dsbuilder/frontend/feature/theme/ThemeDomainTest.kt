package com.dsbuilder.frontend.feature.theme

import com.dsbuilder.frontend.feature.theme.domain.PaletteItem
import com.dsbuilder.frontend.feature.theme.domain.Platform
import com.dsbuilder.frontend.feature.theme.domain.Tenant
import com.dsbuilder.frontend.feature.theme.domain.TenantDirectoryNormalizer
import com.dsbuilder.frontend.feature.theme.domain.ThemeWritePlanBuildResult
import com.dsbuilder.frontend.feature.theme.domain.ThemeWritePlanBuilder
import com.dsbuilder.frontend.feature.theme.domain.Token
import com.dsbuilder.frontend.feature.theme.domain.TokenValue
import com.dsbuilder.frontend.feature.theme.domain.TokenValueNormalizationResult
import com.dsbuilder.frontend.feature.theme.domain.TokenValueNormalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Перенесено из `cli/DsBuilderCliTest.kt` при выносе `feature.theme.domain` в отдельный
 * Gradle-модуль `feature-theme` (ADR-0004).
 */
class ThemeDomainTest {
    @Test
    fun tenantDirectoryNormalizationHandlesSymbolsEmptyNamesAndCollisions() {
        val normalizer = TenantDirectoryNormalizer()

        val result = normalizer.normalize(
            listOf(
                tenant(id = "9095ed0f-tenant", name = "SDDS CS / Consumer"),
                tenant(id = "aaaaaaaa-tenant", name = "???"),
                tenant(id = "bbbbbbbb-tenant", name = "sdds/cs"),
                tenant(id = "cccccccc-tenant", name = "sdds cs"),
            ),
        )

        assertEquals("sdds_cs_consumer", result[0].directoryName)
        assertEquals("aaaaaaaa-tenant", result[1].directoryName)
        assertEquals("sdds_cs_bbbbbbbb", result[2].directoryName)
        assertEquals("sdds_cs_cccccccc", result[3].directoryName)
    }

    @Test
    fun tokenValueNormalizerSupportsAllTokenTypes() {
        val normalizer = TokenValueNormalizer()

        val color = normalizer.normalize(
            token("color-token", "color.name", "color"),
            tokenValue("color-token", value = listOf(JsonPrimitive("#FFFFFF"))),
        )
        val gradient = normalizer.normalize(
            token("gradient-token", "gradient.name", "gradient"),
            tokenValue("gradient-token", value = listOf(jsonObject("from" to "#000000"))),
        )
        val typography = normalizer.normalize(
            token("typography-token", "typography.name", "typography"),
            tokenValue("typography-token", value = listOf(jsonObject("fontSize" to "16"))),
        )
        val shadow = normalizer.normalize(
            token("shadow-token", "shadow.name", "shadow"),
            tokenValue("shadow-token", value = listOf(jsonObject("radius" to "8"))),
        )
        val shape = normalizer.normalize(
            token("shape-token", "shape.name", "shape"),
            tokenValue("shape-token", value = listOf(jsonObject("cornerRadius" to "4"))),
        )
        val webShape = normalizer.normalize(
            token("web-shape-token", "shape.web.name", "shape"),
            tokenValue("web-shape-token", platform = Platform.WEB, value = listOf(JsonPrimitive("4"))),
        )
        val webSpacing = normalizer.normalize(
            token("web-spacing-token", "spacing.1x", "spacing"),
            tokenValue(
                "web-spacing-token",
                platform = Platform.WEB,
                value = listOf(JsonPrimitive("4")),
            ),
        )
        val androidSpacing = normalizer.normalize(
            token("android-spacing-token", "spacing.2x", "spacing"),
            tokenValue(
                "android-spacing-token",
                platform = Platform.ANDROID,
                value = listOf(jsonObject("value" to "2")),
            ),
        )
        val fontFamily = normalizer.normalize(
            token("font-token", "font.name", "fontFamily"),
            tokenValue("font-token", value = listOf(jsonObject("fontFamily" to "Inter"))),
        )

        assertEquals(JsonPrimitive("#FFFFFF"), (color as TokenValueNormalizationResult.Success).value)
        assertTrue((gradient as TokenValueNormalizationResult.Success).value is JsonArray)
        assertTrue((typography as TokenValueNormalizationResult.Success).value is JsonObject)
        assertTrue((shadow as TokenValueNormalizationResult.Success).value is JsonArray)
        assertTrue((shape as TokenValueNormalizationResult.Success).value is JsonObject)
        assertEquals(JsonPrimitive("4"), (webShape as TokenValueNormalizationResult.Success).value)
        assertEquals(JsonPrimitive("4"), (webSpacing as TokenValueNormalizationResult.Success).value)
        assertTrue((androidSpacing as TokenValueNormalizationResult.Success).value is JsonObject)
        assertTrue((fontFamily as TokenValueNormalizationResult.Success).value is JsonObject)
    }

    @Test
    fun tokenValueNormalizerNormalizesNativeGradientStopsAndKeepsWeb() {
        val normalizer = TokenValueNormalizer()
        val gradient = token("gradient-token", "surface.default.negative-gradient", "gradient")
        val layer = Json.parseToJsonElement(
            """{"kind":"linear","angle":111,"locations":[0.1393,2.6994],"colors":["#FFFFFFFF","#F31B31FF"]}""",
        )
        val web = JsonPrimitive("linear-gradient(111deg, #FFFFFF 13.93%, #F31B31 269.94%)")

        val ios = normalizer.normalize(gradient, tokenValue("gradient-token", Platform.IOS, value = listOf(layer)))
        val android = normalizer.normalize(
            gradient,
            tokenValue("gradient-token", Platform.ANDROID, value = listOf(layer)),
        )
        val webValue = normalizer.normalize(gradient, tokenValue("gradient-token", Platform.WEB, value = listOf(web)))

        listOf(ios, android).forEach { result ->
            val layer = ((result as TokenValueNormalizationResult.Success).value as JsonArray).single().jsonObject
            assertEquals(
                listOf(0.1393, 1.0),
                (layer.getValue("locations") as JsonArray).map { it.jsonPrimitive.content.toDouble() },
            )
            assertEquals(
                listOf("#FFFFFFFF", "#FBB2BAFF"),
                (layer.getValue("colors") as JsonArray).map { it.jsonPrimitive.content },
            )
        }
        assertEquals(JsonArray(listOf(web)), (webValue as TokenValueNormalizationResult.Success).value)
    }

    @Test
    fun tokenValueNormalizerFailsOnAngularArcOutsideTurnRange() {
        val normalizer = TokenValueNormalizer()
        val gradient = token("gradient-token", "surface.default.conic-gradient", "gradient")
        val layer = Json.parseToJsonElement(
            """{"kind":"angular","startAngle":-400,"endAngle":300,"centerX":0.5,"centerY":0.5,""" +
                """"locations":[0,1],"colors":["#FF0000FF","#0000FFFF"]}""",
        )

        val shiftable = Json.parseToJsonElement(
            """{"kind":"linear","angle":450,"locations":[0,1],"colors":["#FF0000FF","#0000FFFF"]}""",
        )

        val ios = normalizer.normalize(gradient, tokenValue("gradient-token", Platform.IOS, value = listOf(layer)))
        val android = normalizer.normalize(
            gradient,
            tokenValue("gradient-token", Platform.ANDROID, value = listOf(shiftable, layer)),
        )
        val linear = normalizer.normalize(
            gradient,
            tokenValue("gradient-token", Platform.ANDROID, value = listOf(shiftable)),
        )

        assertEquals(
            "Error: Gradient angles -400…300° of `surface.default.conic-gradient` on ios are outside -360..360 and " +
                "cannot be shifted there by whole turns. Change the platform value.",
            (ios as TokenValueNormalizationResult.Failed).message,
        )
        assertTrue((android as TokenValueNormalizationResult.Failed).message.contains("on android"))
        val angle = ((linear as TokenValueNormalizationResult.Success).value as JsonArray).single().jsonObject["angle"]
        assertEquals(90.0, angle?.jsonPrimitive?.content?.toDouble())
    }

    @Test
    fun themeWritePlanMarksNormalizedGradientInMetaDescription() {
        val beyond = Json.parseToJsonElement(
            """{"kind":"linear","angle":111,"locations":[0.1393,2.6994],"colors":["#FFFFFFFF","#F31B31FF"]}""",
        )
        val within = Json.parseToJsonElement(
            """{"kind":"linear","angle":90,"locations":[0,1],"colors":["#FFFFFFFF","#F31B31FF"]}""",
        )
        val web = JsonPrimitive("linear-gradient(111deg, #FFFFFF 13.93%, #F31B31 269.94%)")
        val result = ThemeWritePlanBuilder().build(
            tenants = listOf(tenant()),
            tokens = listOf(
                token("negative", "surface.default.negative-gradient", "gradient"),
                token("blank", "surface.default.blank-gradient", "gradient").copy(description = ""),
                token("plain", "surface.default.plain-gradient", "gradient").copy(description = "Фон."),
                token("spaces", "surface.default.spaces-gradient", "gradient").copy(description = "   "),
                token("bang", "surface.default.bang-gradient", "gradient").copy(description = "Фон!  "),
            ),
            paletteItems = emptyList(),
            valuesByTenantId = mapOf(
                "tenant-a" to listOf(
                    tokenValue("negative", Platform.IOS, "dark", listOf(beyond), null),
                    tokenValue("negative", Platform.WEB, "dark", listOf(web), null),
                    tokenValue("negative", Platform.IOS, "light", listOf(within), null),
                    tokenValue("blank", Platform.ANDROID, "dark", listOf(beyond), null),
                    tokenValue("plain", Platform.ANDROID, "dark", listOf(within), null),
                    tokenValue("plain", Platform.WEB, "light", listOf(web), null),
                    tokenValue("spaces", Platform.ANDROID, "", listOf(beyond), null),
                    tokenValue("bang", Platform.IOS, "dark", listOf(within), null),
                    tokenValue("bang", Platform.ANDROID, "dark", listOf(beyond), null),
                ),
            ),
        ) as ThemeWritePlanBuildResult.Success

        val meta = Json.parseToJsonElement(result.writePlan.files.first { it.relativePath == "meta.json" }.content)
        val descriptions = (meta.jsonObject.getValue("tokens") as JsonArray).associate {
            it.jsonObject.getValue("name").jsonPrimitive.content to
                it.jsonObject.getValue("description").jsonPrimitive.content
        }

        assertEquals(
            "Token. Градиент нормализован для iOS и Android",
            descriptions.getValue("dark.surface.default.negative-gradient"),
        )
        assertEquals("Token", descriptions.getValue("light.surface.default.negative-gradient"))
        assertEquals(
            "Градиент нормализован для iOS и Android",
            descriptions.getValue("dark.surface.default.blank-gradient"),
        )
        assertEquals("Фон.", descriptions.getValue("dark.surface.default.plain-gradient"))
        assertEquals("Фон.", descriptions.getValue("light.surface.default.plain-gradient"))
        assertEquals(
            "Градиент нормализован для iOS и Android",
            descriptions.getValue("surface.default.spaces-gradient"),
        )
        assertEquals(
            "Фон! Градиент нормализован для iOS и Android",
            descriptions.getValue("dark.surface.default.bang-gradient"),
        )
    }

    @Test
    fun themeWritePlanWritesPaletteLinkedValuesAsReferences() {
        val result = ThemeWritePlanBuilder().build(
            tenants = listOf(tenant()),
            tokens = listOf(
                token("plain", "syntax.default.yellow", "color"),
                token("faded", "data.default.yellow-transparent", "color"),
            ),
            paletteItems = listOf(paletteItem("amber", 300, "#F7C45F")),
            valuesByTenantId = mapOf(
                "tenant-a" to listOf(
                    tokenValue("plain", Platform.ANDROID, "dark", value = null, paletteId = "palette-amber-300"),
                    tokenValue(
                        "faded",
                        Platform.ANDROID,
                        "dark",
                        value = listOf(JsonPrimitive("0.56")),
                        paletteId = "palette-amber-300",
                    ),
                ),
            ),
        ) as ThemeWritePlanBuildResult.Success

        val colors = Json.parseToJsonElement(
            result.writePlan.files.first { it.relativePath == "android/android_color.json" }.content,
        ).jsonObject

        assertEquals("[general.amber.300]", colors.getValue("dark.syntax.default.yellow").jsonPrimitive.content)
        assertEquals(
            "[general.amber.300][0.56]",
            colors.getValue("dark.data.default.yellow-transparent").jsonPrimitive.content,
        )
    }

    @Test
    fun themeWritePlanGroupsKnownValuesIgnoresUnknownValuesAndIgnoresModeLayout() {
        val result = ThemeWritePlanBuilder().build(
            tenants = listOf(tenant()),
            tokens = listOf(
                token("typography-token", "screen-s.header.h2.normal", "typography"),
            ),
            paletteItems = emptyList(),
            valuesByTenantId = mapOf(
                "tenant-a" to listOf(
                    tokenValue(
                        tokenId = "typography-token",
                        platform = Platform.ANDROID,
                        mode = "dark",
                        value = listOf(jsonObject("fontSize" to "16")),
                    ),
                    tokenValue(tokenId = "unknown-token", platform = Platform.WEB),
                ),
            ),
        ) as ThemeWritePlanBuildResult.Success

        val files = result.writePlan.files.associateBy { it.relativePath }

        assertTrue(files.containsKey("android/android_typography.json"))
        assertFalse(files.containsKey("dark/android_typography.json"))
        assertFalse(files.values.any { it.content.contains("unknown-token") })
        assertTrue(files.getValue("android/android_typography.json").content.contains("screen-s.header.h2.normal"))
    }

    @Test
    fun themeWritePlanBuildsPaletteObjectByShadeAndSaturationWithLastValueWinning() {
        val result = ThemeWritePlanBuilder().build(
            tenants = emptyList(),
            tokens = emptyList(),
            paletteItems = listOf(
                paletteItem(shade = "blue", saturation = 100, value = "#EDF8FF"),
                paletteItem(shade = "gray", saturation = 50, value = "#F8F8F8"),
                paletteItem(shade = "blue", saturation = 100, value = "#DFF2FF"),
            ),
            valuesByTenantId = emptyMap(),
        ) as ThemeWritePlanBuildResult.Success
        val palette = result.writePlan.palette.content

        assertEquals("#DFF2FF", palette.getValue("blue").jsonObject.getValue("100").jsonPrimitive.content)
        assertEquals("#F8F8F8", palette.getValue("gray").jsonObject.getValue("50").jsonPrimitive.content)
    }

    @Test
    fun themeWritePlanFailsForMissingEnabledValueAndInvalidValueBeforeWriting() {
        val missing = ThemeWritePlanBuilder().build(
            tenants = listOf(tenant()),
            tokens = listOf(token("color-token", "color.name", "color")),
            paletteItems = emptyList(),
            valuesByTenantId = mapOf("tenant-a" to emptyList()),
        )
        val invalid = ThemeWritePlanBuilder().build(
            tenants = listOf(tenant()),
            tokens = listOf(token("color-token", "color.name", "color")),
            paletteItems = emptyList(),
            valuesByTenantId = mapOf(
                "tenant-a" to listOf(tokenValue("color-token", value = listOf(jsonObject("bad" to "shape")))),
            ),
        )

        assertTrue((missing as ThemeWritePlanBuildResult.Failed).message.contains("Missing value"))
        assertTrue((invalid as ThemeWritePlanBuildResult.Failed).message.contains("Invalid value shape"))
    }

    private fun tenant(
        id: String = "tenant-a",
        name: String = "SDDS CS",
    ): Tenant = Tenant(
        id = id,
        designSystemId = "design-system-a",
        name = name,
        description = "Tenant",
        createdAt = "2026-06-04T07:37:55.526Z",
        updatedAt = "2026-06-04T07:37:55.526Z",
    )

    private fun token(
        id: String,
        name: String,
        type: String,
        enabled: Boolean = true,
    ): Token = Token(
        id = id,
        designSystemId = "design-system-a",
        name = name,
        type = type,
        displayName = name,
        description = "Token",
        enabled = enabled,
        createdAt = "2026-06-04T07:37:55.526Z",
        updatedAt = "2026-06-04T07:37:55.526Z",
    )

    private fun tokenValue(
        tokenId: String,
        platform: Platform = Platform.WEB,
        mode: String = "light",
        value: List<JsonElement>? = listOf(JsonPrimitive("#FFFFFF")),
        paletteId: String? = "palette-a",
    ): TokenValue = TokenValue(
        id = "value-$tokenId-${platform.directoryName}-$mode",
        tokenId = tokenId,
        tenantId = "tenant-a",
        paletteId = paletteId,
        platform = platform,
        mode = mode,
        value = value,
        createdAt = "2026-06-04T07:37:55.526Z",
        updatedAt = "2026-06-04T07:37:55.526Z",
    )

    private fun paletteItem(
        shade: String,
        saturation: Int,
        value: String,
    ): PaletteItem = PaletteItem(
        id = "palette-$shade-$saturation",
        type = "general",
        shade = shade,
        saturation = saturation,
        value = value,
        createdAt = "2026-03-25T10:26:34.485Z",
        updatedAt = "2026-04-09T08:25:46.365Z",
    )

    private fun jsonObject(vararg values: Pair<String, String>): JsonObject = JsonObject(
        values.associate { (key, value) -> key to JsonPrimitive(value) },
    )
}
