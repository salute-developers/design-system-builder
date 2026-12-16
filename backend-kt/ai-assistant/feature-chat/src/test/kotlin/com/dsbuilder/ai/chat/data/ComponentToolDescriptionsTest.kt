package com.dsbuilder.ai.chat.data

import com.dsbuilder.ai.chat.data.tools.ChatToolCatalog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertTrue

/** Описания инструментов компонентов говорят ИИ, что значение свойства `enum` берётся из его списка. */
class ComponentToolDescriptionsTest {
    private val tools = ChatToolCatalog.tools.associateBy { it.name }

    @Test
    fun `component card declares platform format and editor style selection`() {
        val schema = tools.getValue("component_config_get").inputSchema["properties"] as JsonObject
        val formats = schema.getValue("tokenFormat") as JsonObject
        assertTrue("swift" in formats.getValue("enum").toString())
        assertTrue("selectedStyleIds" in schema)
        val description = formats.getValue("description").jsonPrimitive.content
        assertTrue("portal card" in description && "raw token names" in description)
    }

    @Test
    fun `the property read names the values of an enum property`() {
        val read = tools.getValue("component_properties_get")
        assertTrue("enum property also has values" in read.description, read.description)
    }

    @Test
    fun `the property write asks for a literal from the enum values`() {
        val write = tools.getValue("component_property_set")
        assertTrue("enum property takes only a literal value from its values list" in write.description)
        val value = (write.inputSchema["properties"] as JsonObject)["value"] as JsonObject
        assertTrue("enum property" in value.getValue("description").jsonPrimitive.content)
    }
}
