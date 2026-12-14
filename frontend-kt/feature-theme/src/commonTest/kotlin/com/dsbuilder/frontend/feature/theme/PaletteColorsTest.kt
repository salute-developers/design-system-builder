package com.dsbuilder.frontend.feature.theme

import com.dsbuilder.frontend.feature.theme.domain.PaletteColors
import com.dsbuilder.frontend.feature.theme.domain.PaletteColorsBuildResult
import com.dsbuilder.frontend.feature.theme.domain.PaletteColorsBuilder
import com.dsbuilder.frontend.feature.theme.domain.PaletteItem
import com.dsbuilder.frontend.feature.theme.domain.PaletteRamp
import com.dsbuilder.frontend.feature.theme.domain.PaletteTenantSelector
import com.dsbuilder.frontend.feature.theme.domain.Tenant
import com.dsbuilder.frontend.feature.theme.domain.TenantPalette
import com.dsbuilder.frontend.feature.theme.domain.TenantPaletteGroup
import com.dsbuilder.frontend.feature.theme.domain.toJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaletteColorsTest {
    @Test
    fun basePaletteIsOneGroupWithStepsInDescendingOrder() {
        val colors = built(
            PaletteColorsBuilder.fromBase(
                listOf(
                    item("general", "red", 50, "#FFFFFF"),
                    item("general", "red", 500, "#FF293E"),
                    item("additional", "h0", 500, "#FF4747"),
                    item("general", "red", 1000, "#120809"),
                ),
            ),
        )

        assertEquals(
            json("""{"base":{"red":{"1000":"#120809","500":"#FF293E","50":"#FFFFFF"},"h0":{"500":"#FF4747"}}}"""),
            colors.toJson(),
        )
        val red = colors.toJson()["base"]!!.asObject()["red"]!!.asObject()
        assertEquals(listOf("1000", "500", "50"), red.keys.toList())
    }

    @Test
    fun tenantGroupsContainTheWholeTemplateWithGroupRampsOnTop() {
        // Пример из theme-palette-api: в Accent источник слота general.green заменён, Neutral берёт шаблон.
        val palette = TenantPalette(
            groups = listOf(
                TenantPaletteGroup("neutral", "Neutral", emptyList()),
                TenantPaletteGroup(
                    "accent",
                    "Accent",
                    listOf(PaletteRamp("general", "green", mapOf(500 to "#00AA00"))),
                ),
                TenantPaletteGroup(null, "Avatars", emptyList()),
            ),
            template = listOf(
                PaletteRamp("general", "red", mapOf(500 to "#FF293E", 400 to "#FF3D51")),
                PaletteRamp("general", "green", mapOf(500 to "#24B23E", 400 to "#3AC152")),
            ),
        )

        val colors = built(PaletteColorsBuilder.fromTenant(palette)).toJson()

        assertEquals(listOf("neutral", "accent", "Avatars"), colors.keys.toList())
        assertEquals(
            json("""{"red":{"500":"#FF293E","400":"#FF3D51"},"green":{"500":"#24B23E","400":"#3AC152"}}"""),
            colors["neutral"],
        )
        // Ступени, которой нет в растяжке группы, берутся из шаблона — как при раскрытии ссылки токена группы.
        assertEquals(json("""{"500":"#00AA00","400":"#3AC152"}"""), colors["accent"]!!.asObject()["green"])
        assertEquals(colors["neutral"], colors["Avatars"])
    }

    @Test
    fun customGroupWithSystemKeyIsRejected() {
        val palette = TenantPalette(
            groups = listOf(
                TenantPaletteGroup("status", "Статус", emptyList()),
                TenantPaletteGroup(null, "status", emptyList()),
            ),
            template = listOf(PaletteRamp("general", "red", mapOf(500 to "#FF293E"))),
        )

        val result = assertIs<PaletteColorsBuildResult.Failed>(PaletteColorsBuilder.fromTenant(palette))
        assertTrue(result.message.contains("`status`"), result.message)
    }

    @Test
    fun sameShadeOfDifferentTypesIsRejected() {
        val result = assertIs<PaletteColorsBuildResult.Failed>(
            PaletteColorsBuilder.fromBase(
                listOf(item("general", "red", 500, "#FF293E"), item("additional", "red", 500, "#FF4747")),
            ),
        )

        assertTrue(result.message.contains("`general.red`"), result.message)
        assertTrue(result.message.contains("`additional.red`"), result.message)
    }

    @Test
    fun reservedKeysAreRejected() {
        val palette = TenantPalette(
            groups = listOf(TenantPaletteGroup(null, "__proto__", emptyList())),
            template = listOf(PaletteRamp("general", "red", mapOf(500 to "#FF293E"))),
        )

        assertIs<PaletteColorsBuildResult.Failed>(PaletteColorsBuilder.fromTenant(palette))
        assertIs<PaletteColorsBuildResult.Failed>(
            PaletteColorsBuilder.fromBase(listOf(item("general", "constructor", 1, "#000000"))),
        )
    }

    @Test
    fun tenantIsSelectedByIdThenNameThenAlias() {
        val tenants = listOf(tenant("tenant-a", "Main"), tenant("tenant-b", "tenant-a"), tenant("tenant-c", "Dark"))
        val aliases = mapOf("night" to "tenant-c")

        assertEquals("tenant-a", PaletteTenantSelector.select("tenant-a", tenants, aliases)?.id)
        assertEquals("tenant-a", PaletteTenantSelector.select("Main", tenants, aliases)?.id)
        assertEquals("tenant-c", PaletteTenantSelector.select("night", tenants, aliases)?.id)
        assertNull(PaletteTenantSelector.select("missing", tenants, aliases))
    }

    private fun built(result: PaletteColorsBuildResult): PaletteColors =
        assertIs<PaletteColorsBuildResult.Built>(result).colors

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    private fun kotlinx.serialization.json.JsonElement.asObject(): JsonObject = this as JsonObject

    private fun item(type: String, shade: String, saturation: Int, value: String) =
        PaletteItem("$type.$shade.$saturation", type, shade, saturation, value, "", "")

    private fun tenant(id: String, name: String) = Tenant(id, "ds", name, null, "", "")
}
