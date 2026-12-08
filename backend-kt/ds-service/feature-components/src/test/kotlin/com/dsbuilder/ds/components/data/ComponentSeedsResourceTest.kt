package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ComponentSeedsResourceTest {
    @Test
    fun `invalid dependency names and types identify a broken seed`() {
        val names = setOf("Tabs", "TabItem")
        for ((parent, child, type) in listOf(
            Triple("Unknown", "TabItem", "compose"),
            Triple("Tabs", "Unknown", "reuse"),
            Triple("Tabs", "TabItem", "unknown"),
        )) {
            val failure = kotlin.test.assertFailsWith<DesignSystemInitializationException> {
                validateWebSeedDependency(names, parent, child, type)
            }
            val diagnostic = kotlin.test.assertIs<DsFailure.Unprocessable>(failure.failure)
            assertEquals("WEB_SEED_INVALID", diagnostic.code)
            assertTrue("$parent → $child" in diagnostic.message)
        }
    }

    @Test
    fun `unreadable bundled Web resources produce terminal diagnostics`() {
        for (resource in listOf("missing-web-package.json", "web-seed-requirements.json")) {
            val failure = kotlin.test.assertFailsWith<DesignSystemInitializationException> {
                readWebSeed(resource) { Json.parseToJsonElement(it).jsonObject.getValue("absent-section") }
            }
            val diagnostic = kotlin.test.assertIs<DsFailure.Unprocessable>(failure.failure)
            assertEquals("WEB_SEED_INVALID", diagnostic.code)
            assertTrue(resource in diagnostic.message)
        }
    }

    @Test
    fun `canonical component configurations contain references but no property definitions`() {
        val bytes = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json")).use {
            it.readBytes()
        }
        val root = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        val components = root.getValue("components").jsonArray

        assertEquals("91bfd620844dedf64285924ee7840568f944d52de2d918fb1bd02d651d7269f5", bytes.sha256())
        assertEquals(90, components.size)
        assertEquals(38, root.getValue("dependencies").jsonArray.size)
        assertEquals(104, components.sumOf { it.jsonObject.getValue("appearances").jsonArray.size })
        assertTrue(
            components.all { component ->
                val value = component.jsonObject
                "properties" !in value && value.getValue("name").jsonPrimitive.content.isNotBlank()
            },
        )
        assertFalse(components.flatMap { it.jsonObject.getValue("propertyVariations").jsonArray }.isEmpty())
    }

    @Test
    fun `list divider property follows the global metadata name`() {
        val text = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json")).use {
            it.readBytes()
        }
            .decodeToString()
        val list = Json.parseToJsonElement(text).jsonObject.getValue("components").jsonArray
            .single { it.jsonObject.getValue("name").jsonPrimitive.content == "List" }.jsonObject
        val bound = list.getValue("propertyVariations").jsonArray
            .map { it.jsonObject.getValue("property").jsonPrimitive.content }

        assertTrue("listItemDividerHeight" in bound)
        assertFalse("listItemDividerWidth" in text)
    }

    @Test
    fun `skeleton paints the shimmer gradient`() {
        val text = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json")).use {
            it.readBytes()
        }
            .decodeToString()
        val skeleton = Json.parseToJsonElement(text).jsonObject.getValue("components").jsonArray
            .single { it.jsonObject.getValue("name").jsonPrimitive.content == "Skeleton" }.jsonObject
        val bindings = skeleton.getValue("propertyVariations").jsonArray.map { binding ->
            val value = binding.jsonObject
            value.getValue("property").jsonPrimitive.content to value.getValue("variation").jsonPrimitive.content
        }
        val view = skeleton.getValue("appearances").jsonArray.single().jsonObject
            .getValue("values").jsonObject.getValue("view").jsonObject
        fun tokens(style: String) = view.getValue(style).jsonArray
            .map { it.jsonObject }
            .filter { "state" !in it && "token" in it }
            .associate { it.getValue("prop").jsonPrimitive.content to it.getValue("token").jsonPrimitive.content }
        val fades = mapOf(
            "fadeInColor" to "surface.default.transparent-secondary",
            "fadeOutColor" to "surface.default.transparent-tertiary",
        )

        assertTrue("gradientColor" to "view" in bindings)
        assertEquals(fades + ("gradientColor" to "surface.default.skeleton-gradient"), tokens("default"))
        assertEquals(fades + ("gradientColor" to "surface.default.skeleton-deep-gradient"), tokens("lighter"))
    }

    @Test
    fun `properties without a web parameter are not referenced`() {
        val text = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json")).use {
            it.readBytes()
        }
            .decodeToString()
        val components = Json.parseToJsonElement(text).jsonObject.getValue("components").jsonArray
            .associateBy { it.jsonObject.getValue("name").jsonPrimitive.content }
        // Удалены из сидов db-service вместе со значениями: у них нет web-параметра, а метаданные их не содержат.
        val removed = mapOf(
            "Button" to
                listOf("iconColor", "loadingAlpha", "paddingStart", "iconSize", "spinnerStrokeWidth", "valueStyle"),
            "IconButton" to listOf("loadingAlpha", "paddingEnd", "iconSize", "spinnerStrokeWidth"),
            "Checkbox" to listOf("toggleWidth", "toggleCheckedBorderWidth", "toggleIndeterminateIconColor"),
            "Radiobox" to listOf("toggleWidth", "ellipseWidth", "toggleCheckedBorderWidth"),
        )

        removed.forEach { (component, names) ->
            val json = components.getValue(component).toString()
            names.forEach { name -> assertFalse("\"$name\"" in json, "$component.$name") }
        }
    }

    @Test
    fun `combobox chip properties are set only by chipView, as sdds-serv applies chipView over view`() {
        val combobox = component("Combobox")
        val bindings = combobox.getValue("propertyVariations").jsonArray.map { binding ->
            binding.jsonObject.getValue("property").jsonPrimitive.content to
                binding.jsonObject.getValue("variation").jsonPrimitive.content
        }
        val byChipView = bindings.filter { it.second == "chipView" }.map { it.first }.toSet()
        val byView = bindings.filter { it.second == "view" }.map { it.first }.toSet()

        assertEquals(12, byChipView.count { it.startsWith("textFieldChip") })
        assertEquals(emptySet(), byChipView intersect byView)
        val viewValues = combobox.getValue("appearances").jsonArray.flatMap { appearance ->
            appearance.jsonObject.getValue("values").jsonObject.getValue("view").jsonObject.values
                .flatMap { style -> style.jsonArray.map { it.jsonObject.getValue("prop").jsonPrimitive.content } }
        }
        assertEquals(emptyList(), viewValues.filter { it in byChipView })
    }

    @Test
    fun `rating input value gap follows the sdds-serv intersections of size and icon size`() {
        val appearance = component("RatingInput").getValue("appearances").jsonArray.single().jsonObject
        val gaps = appearance.getValue("combinations").jsonArray.map { it.jsonObject }
            .filter { it.getValue("prop").jsonPrimitive.content == "valueGap" }
            .associate { combination ->
                val styles = combination.getValue("styles").jsonObject
                val size = styles.getValue("size").jsonPrimitive.content
                val iconSize = styles.getValue("iconSize").jsonPrimitive.content
                "$size/$iconSize" to combination.getValue("value").jsonPrimitive.content
            }

        assertEquals(22, gaps.size)
        assertEquals(44, appearance.getValue("combinations").jsonArray.size)
        assertEquals("20", gaps["h1/s"])
        assertEquals("24", gaps["h1/l"])
        assertFalse("h4/s" in gaps)
    }

    @Test
    fun `style names of a variation differ not only by case`() {
        val text = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json")).use {
            it.readBytes()
        }
            .decodeToString()
        // Импорт сравнивает имена стилей без учёта регистра: `Accent` и `accent` склеились бы в один стиль.
        val clashes = Json.parseToJsonElement(text).jsonObject.getValue("components").jsonArray.flatMap { component ->
            val name = component.jsonObject.getValue("name").jsonPrimitive.content
            component.jsonObject.getValue("variations").jsonArray.flatMap { variation ->
                variation.jsonObject.getValue("styles").jsonArray
                    .map { it.jsonObject.getValue("name").jsonPrimitive.content }
                    .groupBy(String::lowercase).filterValues { it.size > 1 }
                    .map { (_, styles) ->
                        "$name.${variation.jsonObject.getValue(
                            "name",
                        ).jsonPrimitive.content}: $styles"
                    }
            }
        }
        assertEquals(emptyList(), clashes)
    }

    private fun component(name: String) =
        Json.parseToJsonElement(
            requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json")).use {
                it.readBytes()
            }.decodeToString(),
        ).jsonObject.getValue("components").jsonArray
            .single { it.jsonObject.getValue("name").jsonPrimitive.content == name }.jsonObject

    private fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256")
        .digest(this)
        .joinToString("") { byte -> "%02x".format(byte) }
}
