package com.dsbuilder.ds.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Проверяет доказанные расхождения с SDDS Serv и обычное определение round.circle. */
class ServTokenCatalogTest {
    @Test
    fun `serv gradients syntax colors and circle are present with consistent initial types`() {
        fun resource(name: String) = requireNotNull(
            javaClass.classLoader.getResourceAsStream("dsbuilder/ds/seeds/$name"),
        )
            .bufferedReader().use { Json.parseToJsonElement(it.readText()) }
        val definitions = resource("token-definitions.json").jsonArray.map { it.jsonObject }
        val values = resource("token-initial-values.json").jsonObject.getValue("values").jsonArray.map { it.jsonObject }
        val types = definitions.groupBy { it.getValue("name").jsonPrimitive.content }
        types.forEach { (name, entries) ->
            assertEquals(1, entries.map { it.getValue("type") }.distinct().size, name)
        }
        val families = mapOf(
            "outline" to listOf(
                "accent-minor-gradient", "promo-gradient", "promo-minor-gradient", "transparent-accent-gradient",
            ),
            "surface" to listOf(
                "accent-minor-gradient", "promo-gradient", "promo-minor-gradient",
                "transparent-accent-gradient", "transparent-promo-gradient",
            ),
            "text" to listOf("accent-minor-gradient", "promo-gradient", "promo-minor-gradient"),
        )
        families.forEach { (category, names) ->
            names.forEach { name ->
                listOf("default", "on-dark", "on-light", "inverse").forEach { context ->
                    listOf("", "-hover", "-active").forEach { state ->
                        val key = "$category.$context.$name$state"
                        assertEquals("gradient", types.getValue(key).first().getValue("type").jsonPrimitive.content)
                    }
                }
            }
        }
        assertEquals(72, types.keys.count { it.startsWith("syntax.") })
        assertTrue("round.circle" in types)
        values.forEach { value ->
            val name = value.getValue("name").jsonPrimitive.content
            assertEquals(types.getValue(name).first().getValue("type"), value.getValue("type"), name)
        }
    }
}
