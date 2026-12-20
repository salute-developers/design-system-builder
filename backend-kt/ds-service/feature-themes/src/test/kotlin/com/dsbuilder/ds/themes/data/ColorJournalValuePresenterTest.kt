package com.dsbuilder.ds.themes.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ColorJournalValuePresenterTest {
    private val presenter = ColorJournalValuePresenter()

    @Test
    fun `native stop reorder is one structural record matching the restore contract`() {
        val before = """[{"kind":"linear","angle":45,"colors":["#FF0000","#0000FF"],"locations":[0,1]}]"""
        val after = """[{"kind":"linear","angle":45,"colors":["#0000FF","#FF0000"],"locations":[0,1]}]"""
        for (platform in listOf("ios", "android")) {
            val result = requireNotNull(presenter.present("gradient", state(platform, before), state(platform, after)))
            assertNull(result.fields)
        }
    }

    @Test
    fun `native stop color is one parameter with an addressed revert path`() {
        val before = """[{"kind":"linear","angle":45,"colors":["#FF0000","#0000FF"],"locations":[0,1]}]"""
        val after = before.replace("#0000FF", "#00FF00")
        val field = requireNotNull(presenter.present("gradient", state("ios", before), state("ios", after)))
            .fields!!.single()
        assertEquals("Стоп 2 · цвет", field.label)
        assertEquals(setOf("/value/0/colors/1"), field.revertPaths)
        assertEquals(JsonPrimitive("#0000FF"), field.before)
    }

    @Test
    fun `stop position beyond the gradient line is shown as written`() {
        val nativeBefore = """[{"kind":"linear","angle":111,"colors":["#FFFFFF","#F31B31"],"locations":[0.1393,1]}]"""
        val nativeAfter = nativeBefore.replace("0.1393,1]", "0.1393,2.6994]")
        val native = requireNotNull(
            presenter.present("gradient", state("ios", nativeBefore), state("ios", nativeAfter)),
        )
            .fields!!.single()
        val webBefore = """["linear-gradient(111deg, #FFFFFF 13.93%, #F31B31 100%)"]"""
        val webAfter = webBefore.replace("100%", "269.94%")
        val web = requireNotNull(presenter.present("gradient", state("web", webBefore), state("web", webAfter)))
            .fields!!.single()
        assertEquals(JsonPrimitive("269.94%"), native.after)
        assertEquals(JsonPrimitive("269.94%"), web.after)
    }

    @Test
    fun `radial center combines both coordinates into one visible field`() {
        val before = """[{"kind":"radial","centerX":0.5,"centerY":0.5,"startRadius":0,"endRadius":0.3,
            "colors":["#FF0000","#0000FF"],"locations":[0,1]}]"""
        val after = before.replace("\"centerX\":0.5", "\"centerX\":0.6").replace("\"centerY\":0.5", "\"centerY\":0.7")
        val field = requireNotNull(presenter.present("gradient", state("ios", before), state("ios", after)))
            .fields!!.single()
        assertEquals("Центр", field.label)
        assertEquals(JsonPrimitive("60% · 70%"), field.after)
        assertEquals(setOf("/value/0/centerX", "/value/0/centerY"), field.revertPaths)
    }

    @Test
    fun `elliptical radial shows both radii`() {
        val before = """["radial-gradient(88% 88% at 0% 100%, #00789999 0%, #197D6100 100%)"]"""
        val after = before.replace("88% 88%", "88% 150%")
        val field = requireNotNull(presenter.present("gradient", state("web", before), state("web", after)))
            .fields!!.single()
        assertEquals("Радиус", field.label)
        assertEquals(JsonPrimitive("88%"), field.before)
        assertEquals(JsonPrimitive("88% · 150%"), field.after)
    }

    @Test
    fun `web gradient parameters keep whole record revert when CSS has several edits`() {
        val before = """["linear-gradient(45deg, #FF0000 0%, #0000FF 100%)"]"""
        val after = before.replace("45deg", "90deg").replace("#0000FF", "#00FF00")
        val fields = requireNotNull(presenter.present("gradient", state("web", before), state("web", after))).fields!!
        assertEquals(listOf("Угол", "Стоп 2 · цвет"), fields.map { it.label })
        assertEquals(listOf(emptySet(), emptySet()), fields.map { it.revertPaths })
    }

    @Test
    fun `changing paint kind stays a structural record`() {
        val before = """["#FF0000"]"""
        val after = """["linear-gradient(45deg, #FF0000 0%, #0000FF 100%)"]"""
        val result = requireNotNull(presenter.present("gradient", state("web", before), state("web", after)))
        assertNull(result.fields)
    }

    @Test
    fun `several gradient layers are one structural record so no layer is lost`() {
        val before = """["linear-gradient(45deg, #FF0000 0%, #0000FF 100%)",
            "linear-gradient(30deg, #FF0000 0%, #0000FF 100%)"]"""
        val after = before.replace("45deg", "90deg").replace("30deg", "60deg")
        val result = requireNotNull(presenter.present("gradient", state("web", before), state("web", after)))
        assertNull(result.fields)
    }

    private fun state(platform: String, value: String) = JsonObject(
        mapOf("platform" to JsonPrimitive(platform), "value" to Json.parseToJsonElement(value)),
    )
}
