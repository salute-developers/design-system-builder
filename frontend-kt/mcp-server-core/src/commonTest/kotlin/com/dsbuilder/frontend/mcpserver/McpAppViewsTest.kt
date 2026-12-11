package com.dsbuilder.frontend.mcpserver

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpAppViewsTest {
    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun filtersBothReadRepresentationsAndKeepsRendererArgumentsLocal() = runTest {
        val arguments = obj("""{"appearanceId":"a","propertyNames":["height"],"tokenFormat":"xml"}""")
        val response = callAppView("component_config_get", arguments) { name, args ->
            when (name) {
                "component_config_get" -> {
                    assertEquals(obj("""{"appearanceId":"a"}"""), args)
                    val data = """{"propertyValues":[{"propertyName":"height"},{"propertyName":"shape"}]}"""
                    McpToolResult(false, """{"data":$data}""")
                }
                else -> error("Unavailable preview")
            }
        }
        assertFalse(response.isError)
        assertEquals(obj("""{"data":{"propertyValues":[{"propertyName":"height"}]}}"""), obj(response.body))
        assertEquals(obj(response.body), response.structuredContent?.get("payload"))
    }

    @Test
    fun malformedReadResultsReplaceSuccessfulContent() = runTest {
        for (body in listOf("success", "{}", """{"items":{}}""", """{"items":[3]}""")) {
            val result = callAppView("tokens_list", obj("{}")) { _, _ -> McpToolResult(false, body) }
            assertTrue(result.isError)
            assertEquals("INVALID_BACKEND_RESPONSE", obj(result.body).getValue("code").jsonPrimitive.content)
            assertNull(result.structuredContent)
        }
    }

    @Test
    fun invalidViewInputsFailBeforeBackendRead() = runTest {
        for (args in listOf("""{"propertyNames":3}""", """{"tokenFormat":"ruby"}""")) {
            val result = callAppView("component_config_get", obj(args)) { _, _ -> error("Unexpected backend call") }
            assertTrue(result.isError)
            assertEquals("INVALID_ARGUMENT", obj(result.body).getValue("code").jsonPrimitive.content)
        }
    }
}
