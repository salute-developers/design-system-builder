package com.dsbuilder.ds.themes.domain.palette

import com.dsbuilder.ds.themes.domain.ThemePaletteType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArchivedPaletteCodecTest {
    private val green = PaletteRampRef(ThemePaletteType.GENERAL, "green")
    private val blue = PaletteRampRef(ThemePaletteType.GENERAL, "blue")
    private val state = TenantPaletteState(
        editRevision = 3,
        template = mapOf(green to mapOf(500 to "#00FF00"), blue to mapOf(500 to "#0000FF")),
        groups = listOf(
            StoredPaletteGroup("a", PaletteGroupKind.SYSTEM, SystemPaletteGroup.ACCENT, "Accent"),
            StoredPaletteGroup("b", PaletteGroupKind.CUSTOM, null, "Бренд"),
        ),
        ramps = listOf(
            StoredPaletteRamp("a", green, blue, false, PaletteRampOrigin.TEMPLATE, null, mapOf(500 to "#a3d9c5")),
            StoredPaletteRamp(
                "b",
                blue,
                blue,
                true,
                PaletteRampOrigin.REBUILD,
                PaletteAnchor(500, "#0000FF"),
                emptyMap(),
            ),
        ),
        tokenGroups = mapOf("token-1" to "b"),
    )

    @Test
    fun `encoded palette parses back without identifiers`() {
        val encoded = ArchivedPaletteCodec.encode(state, mapOf("token-1" to "text.accent"))
        val parsed = ArchivedPaletteCodec.parse(encoded, setOf("text.accent")).getOrThrow()
        assertEquals(state.template, parsed.template)
        assertEquals(listOf("Accent", "Бренд"), parsed.groups.map { it.label })
        assertEquals(blue, parsed.groups.first().ramps.single().source)
        assertEquals(mapOf(500 to "#a3d9c5"), parsed.groups.first().ramps.single().steps)
        assertEquals(PaletteAnchor(500, "#0000FF"), parsed.groups.last().ramps.single().anchor)
        assertEquals(mapOf("text.accent" to "Бренд"), parsed.tokenGroups)
    }

    @Test
    fun `invalid palettes are rejected with a reason`() {
        val encoded = ArchivedPaletteCodec.encode(state, mapOf("token-1" to "text.accent"))
        fun broken(transform: (String) -> String): Result<ArchivedTenantPalette> =
            ArchivedPaletteCodec.parse(
                Json.parseToJsonElement(transform(encoded.toString())).jsonObject,
                setOf("text.accent"),
            )
        listOf<(String) -> String>(
            { it.replace("Бренд", "accent") },
            { it.replace("\"#a3d9c5\"", "\"green\"") },
            { it.replace("\"source\":\"general.blue\"", "\"source\":\"general.red\"") },
            { it.replace("Бренд", "x".repeat(65)) },
            { it.replace("\"kind\":\"custom\"", "\"kind\":\"system\"") },
            { it.replace("\"shade\":\"green\"", "\"shade\":\"blue\"") },
        ).forEach { transform -> assertTrue(broken(transform).isFailure, transform(encoded.toString())) }
        assertTrue(ArchivedPaletteCodec.parse(encoded, emptySet()).isFailure, "привязка к необъявленному токену")
        assertTrue(ArchivedPaletteCodec.parse(JsonObject(emptyMap()), emptySet()).isFailure)
    }
}
