package com.dsbuilder.frontend.mcpserver

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal const val APP_MIME_TYPE = "text/html;profile=mcp-app"

internal enum class McpAppView(val operation: String, val uri: String) {
    TOKENS("tokens_list", "ui://dsbuilder/tokens-v2.html"),
    VALUES("token_values_get", "ui://dsbuilder/tokens-v2.html"),
    COMPONENT("component_config_get", "ui://dsbuilder/component-v3.html"),
}

internal val appViews = McpAppView.entries.associateBy { it.operation }

internal val appReadTools = appViews.keys + setOf(
    "code_binding_get", "code_binding_search", "component_configurations_list", "component_dependencies_get",
    "component_get", "component_properties_get", "component_styles_get", "component_tokens_get",
    "component_variations_get", "components_list", "design_system_get_context", "design_system_versions_list",
    "design_systems_list", "documentation_fetch", "documentation_get_navigation", "documentation_get_page",
    "documentation_publications_list", "documentation_search", "icons_search", "projects_list", "tenants_list",
    "token_get", "token_groups_list",
)

private val formatInput = McpToolInputDefinition(
    description = "Set swift for iOS/SwiftUI, kotlin for Compose, xml for Android XML, or react for React. " +
        "An explicit format hides the picker. Omit for a general request.",
    allowedValues = listOf("raw", "swift", "kotlin", "xml", "react"),
)
private val componentInputs = mapOf(
    "previewTenantId" to McpToolInputDefinition(description = "Theme ID for a web preview when multiple themes exist."),
    "tokenFormat" to formatInput,
)

private fun appInputs(view: McpAppView?): Map<String, McpToolInputDefinition> = when (view) {
    McpAppView.COMPONENT -> componentInputs
    McpAppView.TOKENS -> mapOf("tokenFormat" to formatInput)
    else -> emptyMap()
}

internal fun withAppInputs(tool: McpToolDefinition): McpToolDefinition =
    tool.copy(inputSchema = tool.inputSchema + appInputs(appViews[tool.name]))

@Serializable
internal data class McpAppContent(val operation: String, val payload: JsonObject, val preview: ButtonPreview? = null)

internal typealias ReadTool = suspend (String, JsonObject) -> McpToolResult

private fun viewError(code: String, message: String) =
    McpToolResult(isError = true, body = Json.encodeToString(McpToolError(code, message)))

internal fun invalidViewResult(): McpToolResult =
    viewError("INVALID_BACKEND_RESPONSE", "Unable to read the result for this view.")

internal suspend fun callAppView(name: String, arguments: JsonObject, read: ReadTool): McpToolResult {
    val view = appViews.getValue(name)
    val inputs = appInputs(view)
    val error = inputObjectError(JsonObject(arguments.filterKeys { it in inputs }), inputs)
    val names = arguments["propertyNames"]?.takeIf { view == McpAppView.COMPONENT }
    val validation = error ?: names?.let { inputError(it, propertyNamesInput, "propertyNames") }
    if (validation != null) return viewError("INVALID_ARGUMENT", validation)
    val forwarded = arguments - inputs.keys
    val result = read(name, JsonObject(if (names != null) forwarded - "propertyNames" else forwarded))
    return if (result.isError) result else view.content(result, arguments, names as? JsonArray, read)
}

private suspend fun McpAppView.content(
    result: McpToolResult,
    arguments: JsonObject,
    names: JsonArray?,
    read: ReadTool,
): McpToolResult = try {
    val payload = Json.parseToJsonElement(result.body).jsonObject
    val rows = when (this) {
        McpAppView.TOKENS -> payload.getValue("items")
        McpAppView.VALUES -> payload.getValue("data")
        McpAppView.COMPONENT -> payload.getValue("data").jsonObject.getValue("propertyValues")
    }.jsonArray
    require(rows.all { it is JsonObject })
    val preview = if (this == McpAppView.COMPONENT) buttonPreview(arguments, payload, read) else null
    val filtered = if (names != null) filterProperties(payload, names) else payload
    val content = McpAppContent(operation, filtered, preview)
    result.copy(
        body = if (names != null) filtered.toString() else result.body,
        structuredContent = Json.encodeToJsonElement(McpAppContent.serializer(), content).jsonObject,
    )
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: IllegalArgumentException) {
    invalidViewResult()
} catch (_: NoSuchElementException) {
    invalidViewResult()
}

internal val propertyNamesInput = McpToolInputDefinition(
    type = "array",
    itemType = "string",
    description = "Exact property names from component_properties_get. Omit for all effective properties.",
)

internal fun filterProperties(payload: JsonObject, names: JsonArray): JsonObject {
    val data = payload.getValue("data").jsonObject
    val rows = data.getValue("propertyValues").jsonArray.filter { it.jsonObject["propertyName"] in names }
    return JsonObject(payload + ("data" to JsonObject(data + ("propertyValues" to JsonArray(rows)))))
}

private fun objectSchema(properties: Map<String, JsonElement>, vararg required: String): JsonObject = buildJsonObject {
    put("type", "object")
    put("properties", JsonObject(properties))
    put("required", JsonArray(required.map(::JsonPrimitive)))
}

private fun previewSchema(): JsonObject {
    val string = buildJsonObject { put("type", "string") }
    val states = buildJsonObject {
        put("type", "array")
        put("items", string)
    }
    val row =
        objectSchema(mapOf("name" to string, "states" to states, "value" to JsonObject(emptyMap())), "name", "states")
    val rows = buildJsonObject {
        put("type", "array")
        put("items", row)
    }
    return objectSchema(
        mapOf("title" to string, "theme" to string, "mode" to string, "rows" to rows, "reason" to string),
    )
}

internal fun McpAppView.outputProperties(): JsonObject {
    val obj = buildJsonObject { put("type", "object") }
    val rows = buildJsonObject {
        put("type", "array")
        put("items", obj)
    }
    val payload = when (this) {
        McpAppView.TOKENS -> objectSchema(mapOf("items" to rows), "items")
        McpAppView.VALUES -> objectSchema(mapOf("data" to rows), "data")
        McpAppView.COMPONENT -> objectSchema(
            mapOf("data" to objectSchema(mapOf("propertyValues" to rows), "propertyValues")),
            "data",
        )
    }
    return buildJsonObject {
        put("operation", buildJsonObject { put("const", operation) })
        put("payload", payload)
        if (this@outputProperties == McpAppView.COMPONENT) put("preview", previewSchema())
    }
}
