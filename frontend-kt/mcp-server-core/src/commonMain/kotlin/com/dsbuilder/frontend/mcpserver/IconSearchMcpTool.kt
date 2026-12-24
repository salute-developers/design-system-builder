package com.dsbuilder.frontend.mcpserver

import com.dsbuilder.frontend.feature.components.application.IconSearchQuery
import com.dsbuilder.frontend.feature.components.application.SearchIconsUseCase
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

internal val iconSearchTool = McpToolDefinition(
    name = "icons_search",
    description = "Search published icons by name, property key or alias (e.g. закрыть). " +
        "Use variants[].value for component properties and svgUrl for preview. " +
        "Refine the query if total exceeds the returned count. No login required.",
    inputSchema = mapOf(
        "query" to McpToolInputDefinition(
            description = "Case-insensitive substring.",
            required = true,
        ),
        "projectId" to McpToolInputDefinition(
            description = "Explicit project ID. Like designSystem, skips workspace .env.",
        ),
        "designSystem" to McpToolInputDefinition(
            description = "dsbuilder://projects/{id}/design-systems/{id} link.",
        ),
        "size" to McpToolInputDefinition(
            type = "integer",
            description = "16, 24 or 36 pixels. Omit for all sizes.",
        ),
        "style" to McpToolInputDefinition(
            description = "Exact icon style. Omit for all styles.",
            allowedValues = listOf("outline", "outline-bold", "fill", "none"),
        ),
        "category" to McpToolInputDefinition(
            description = "Exact category name.",
        ),
        "limit" to McpToolInputDefinition(
            type = "integer",
            description = "Maximum icons, 1..50. Default 20.",
        ),
    ),
)

internal class IconSearchMcpTool(
    private val reader: SearchIconsUseCase?,
    private val context: McpReadToolContext,
) {
    suspend fun search(args: JsonObject): McpToolResult = with(context) {
        val error = inputObjectError(args, iconSearchTool.inputSchema) ?: validate(args)
        if (error != null) return@with invalidArgument(error)
        val useCase = reader ?: return@with backendReaderUnavailable()
        val query = IconSearchQuery(
            query = args.getValue("query").jsonPrimitive.content,
            projectId = args.optional("projectId"),
            size = args.optional("size")?.toInt(),
            style = args.optional("style"),
            category = args.optional("category"),
            limit = args.optional("limit")?.toInt() ?: 20,
        )
        useCase.execute(query, runtimeRequest(args)).toMcpResult()
    }

    private fun validate(args: JsonObject): String? = when {
        args.values.any { it.jsonPrimitive.content.isBlank() } -> "Fields must not be blank."
        "projectId" in args && "designSystem" in args -> "Pass either projectId or designSystem."
        args["projectId"]?.jsonPrimitive?.content in setOf(".", "..") -> "Invalid projectId."
        "size" in args && args["size"].toString() !in setOf("16", "24", "36") -> "Expected size 16, 24 or 36."
        "limit" in args && args["limit"].toString().toIntOrNull() !in 1..50 -> "Expected limit 1..50."
        else -> null
    }
}
