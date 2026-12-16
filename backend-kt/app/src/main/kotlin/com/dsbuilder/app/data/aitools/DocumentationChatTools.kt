package com.dsbuilder.app.data.aitools

import com.dsbuilder.ai.chat.domain.ToolResult
import com.dsbuilder.ai.chat.domain.documentationPlatform
import com.dsbuilder.documentation.search.application.DocumentationSearchOutcome
import com.dsbuilder.documentation.search.application.DocumentationSearchPage
import com.dsbuilder.documentation.search.application.DocumentationSearchRequest
import com.dsbuilder.documentation.search.application.KnowledgeChunkDto
import com.dsbuilder.documentation.search.application.compact
import com.dsbuilder.ds.core.application.DsFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Чтение опубликованной документации в границах проекта и дизайн-системы текущего хода. */
internal fun documentationChatTools(
    search: suspend (DocumentationSearchRequest) -> DocumentationSearchOutcome,
    fetch: suspend (String, String) -> KnowledgeChunkDto?,
): List<DsChatTool> = listOf(DocumentationSearchChatTool(search), DocumentationFetchChatTool(fetch))

private class DocumentationSearchChatTool(
    private val search: suspend (DocumentationSearchRequest) -> DocumentationSearchOutcome,
) : DsChatTool {
    override val name = "documentation_search"

    override suspend fun run(arguments: JsonObject, call: DsToolCall): ToolResult {
        val platform = arguments.text("platform")?.let(::documentationPlatform)?.takeIf(String::isNotEmpty)
            ?: return call.invalidArgument("invalid_query")
        val query = arguments.text("query")
            ?.takeIf(String::isNotBlank)
            ?.takeIf { it.encodeToByteArray().size <= MAX_QUERY_BYTES }
            ?: return call.invalidArgument("invalid_query")
        val cursor = arguments.componentLong("cursor") ?: 0L
        return if (cursor in 0L..MAX_CURSOR) {
            searchPage(call, platform, query, cursor.toInt())
        } else {
            call.invalidArgument("invalid_cursor")
        }
    }

    private suspend fun searchPage(call: DsToolCall, platform: String, query: String, cursor: Int): ToolResult {
        val request = DocumentationSearchRequest(
            projectId = call.readContext().principal.projectId,
            designSystemId = call.designSystemId.toString(),
            platform = platform,
            version = "",
            query = query,
            cursor = cursor,
            limit = PAGE_SIZE,
        )
        return when (val result = search(request)) {
            DocumentationSearchOutcome.InvalidQuery -> call.invalidArgument("invalid_query")
            DocumentationSearchOutcome.PublicationNotFound -> call.reject(DsFailure.NotFound)
            is DocumentationSearchOutcome.Found -> ToolResult(
                "",
                name,
                Json.encodeToString(DocumentationSearchPage.serializer(), result.page),
                false,
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 8
        const val MAX_QUERY_BYTES = 1024
        const val MAX_CURSOR = 1000L
    }
}

private class DocumentationFetchChatTool(
    private val fetch: suspend (String, String) -> KnowledgeChunkDto?,
) : DsChatTool {
    override val name = "documentation_fetch"

    override suspend fun run(arguments: JsonObject, call: DsToolCall): ToolResult {
        val url = arguments.text("kbUrl") ?: return call.invalidArgument("invalid_url")
        val chunk = fetch(call.readContext().principal.projectId, url)?.takeIf {
            it.designSystemId == call.designSystemId.toString()
        } ?: return call.reject(DsFailure.NotFound)
        return ToolResult("", name, Json.encodeToString(chunk.compact()), false)
    }
}
