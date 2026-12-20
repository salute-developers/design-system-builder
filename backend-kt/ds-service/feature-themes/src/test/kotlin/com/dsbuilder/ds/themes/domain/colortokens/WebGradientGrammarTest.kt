package com.dsbuilder.ds.themes.domain.colortokens

import com.dsbuilder.ds.themes.domain.ThemePaletteType
import com.dsbuilder.ds.themes.domain.palette.PaletteRampRef
import com.dsbuilder.ds.themes.domain.palette.PaletteReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebGradientGrammarTest {
    private val green = PaletteRampRef(ThemePaletteType.GENERAL, "green")

    @Test
    fun `linear radial and conic forms of the editor are parsed`() {
        assertEquals(
            WebGradientLayer.Linear(
                45.0,
                listOf(GradientStop(StopColor.Hex("#1A9E32FF"), 0.0), GradientStop(StopColor.Hex("#04C6C9FF"), 99.688)),
            ),
            WebGradientGrammar.parse("linear-gradient(45.00deg, #1A9E32FF 0%, #04C6C9FF 99.688%)"),
        )
        assertEquals(
            WebGradientLayer.Radial(
                50.0,
                50.0,
                25.0,
                75.0,
                listOf(GradientStop(StopColor.Hex("#FFFFFF"), 0.0), GradientStop(StopColor.Hex("#000000"), 100.0)),
            ),
            WebGradientGrammar.parse("radial-gradient(50% 50% at 25% 75%, #FFFFFF 0%, #000000 100%)"),
        )
        val conic = WebGradientGrammar.parse(
            "conic-gradient(from 90deg at 50% 50%, [general.green.500][0.8] 0%, #04C6C9FF 100%)",
        )
        assertEquals(
            WebGradientLayer.Conic(
                90.0,
                50.0,
                50.0,
                listOf(
                    GradientStop(StopColor.Ref(PaletteReference(green, 500, 0.8)), 0.0),
                    GradientStop(StopColor.Hex("#04C6C9FF"), 100.0),
                ),
            ),
            conic,
        )
        val equalPositions = WebGradientGrammar.parse("linear-gradient(-10deg,#FFF000 0%,#FFF000 0%,#000000 100%)")
        assertEquals(-10.0, (equalPositions as WebGradientLayer.Linear).angle)
        assertEquals(3, equalPositions.stops.size)
    }

    @Test
    fun `stops beyond the gradient line are kept as written`() {
        val figma = WebGradientGrammar.parse("linear-gradient(111deg, #FFFFFF 13.93%, #F31B31 269.94%)")
        assertEquals(listOf(13.93, 269.94), (figma as WebGradientLayer.Linear).stops.map { it.position })
        val negative = WebGradientGrammar.parse("linear-gradient(90deg, #FFFFFF -20%, #000000 100%)")
        assertEquals(-20.0, (negative as WebGradientLayer.Linear).stops.first().position)
        val bounds = WebGradientGrammar.parse("radial-gradient(50% 50% at 50% 50%, #FFFFFF -1000%, #000000 1000%)")
        assertEquals(listOf(-1000.0, 1000.0), bounds?.stops?.map { it.position })
    }

    @Test
    fun `elliptical radial from Figma keeps both radii`() {
        val layer = WebGradientGrammar.parse(
            "radial-gradient(88.00% 150.00% at 0% 100%, #00789999 0%, #197D6100 100%)",
        ) as WebGradientLayer.Radial
        assertEquals(
            listOf(88.0, 150.0, 0.0, 100.0),
            listOf(layer.radiusX, layer.radiusY, layer.centerX, layer.centerY),
        )
    }

    @Test
    fun `forms outside the editor grammar are rejected`() {
        listOf(
            "linear-gradient(90deg, #FFFFFF 0%)",
            "linear-gradient(90deg, #FFFFFF 60%, #000000 40%)",
            "linear-gradient(90deg, #FFFFFF 0%, #000000 1000.1%)",
            "linear-gradient(90deg, #FFFFFF -1000.1%, #000000 100%)",
            "linear-gradient(to right, #FFFFFF 0%, #000000 100%)",
            "linear-gradient(90deg, #FFF 0%, #000000 100%)",
            "linear-gradient(90deg, red 0%, #000000 100%)",
            "linear-gradient(90deg, #FFFFFF, #000000)",
            "radial-gradient(circle at 50% 50%, #FFFFFF 0%, #000000 100%)",
            "radial-gradient(50% 50% at 150% 50%, #FFFFFF 0%, #000000 100%)",
            "conic-gradient(90deg at 50% 50%, #FFFFFF 0%, #000000 100%)",
            "conic-gradient(from 90deg, #FFFFFF 0%, #000000 100%)",
            "linear-gradient(90deg, [general.green.500][1.5] 0%, #000000 100%)",
            "repeating-linear-gradient(90deg, #FFFFFF 0%, #000000 100%)",
            "#FFFFFF",
        ).forEach { assertNull(WebGradientGrammar.parse(it), it) }
        assertTrue(WebGradientGrammar.isFunction("linear-gradient(to right, #FFFFFF 0%, #000000 100%)"))
    }
}
