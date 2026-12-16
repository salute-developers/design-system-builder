package com.dsbuilder.app.data.aitools

import com.dsbuilder.ai.chat.application.ChatToolContext
import com.dsbuilder.authorization.ProjectActorType
import com.dsbuilder.authorization.ProjectPrincipal
import com.dsbuilder.documentation.search.application.DocumentationSearchOutcome
import com.dsbuilder.documentation.search.application.DocumentationSearchPage
import com.dsbuilder.documentation.search.application.KnowledgeChunkDto
import com.dsbuilder.documentation.search.application.SearchPublication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DocumentationChatToolsTest {
    private val system = UUID.randomUUID().toString()
    private val context = ChatToolContext(
        ProjectPrincipal(ProjectActorType.USER, "user", "project", projectRole = "owner"),
        system,
        "correlation",
    )

    @Test
    fun searchUsesTheChatScopeAndPreservesEmptyResults() = runBlocking {
        val tools = documentationChatTools(
            search = {
                assertEquals("project", it.projectId)
                assertEquals(system, it.designSystemId)
                assertEquals("swiftui", it.platform)
                assertEquals("Select", it.query)
                DocumentationSearchOutcome.Found(
                    DocumentationSearchPage(emptyList(), null),
                    SearchPublication("publication", system, "1.0", "swiftui"),
                )
            },
            fetch = { _, _ -> error("Unexpected fetch") },
        )
        val search = tools.first { it.name == "documentation_search" }
        val call = DsToolCall(search.name, context)
        for (platform in listOf("ios", " Swift ", "SwiftUI")) {
            val args = json("""{"platform":"$platform","query":"Select","designSystemId":"other"}""")
            val result = search.run(args, call)
            assertFalse(result.isError)
            assertEquals("[]", json(result.content)["items"].toString())
        }
    }

    @Test
    fun invalidSearchArgumentsAreRejectedBeforeLookup() = runBlocking {
        val search = documentationChatTools(
            search = { error("Unexpected search") },
            fetch = { _, _ -> error("Unexpected fetch") },
        ).first { it.name == "documentation_search" }
        val call = DsToolCall(search.name, context)
        val cases = listOf(
            """{"platform":" ","query":"Select"}""" to "invalid_query",
            """{"platform":"ios","query":" "}""" to "invalid_query",
            """{"platform":"ios","query":"${"я".repeat(513)}"}""" to "invalid_query",
            """{"platform":"ios","query":"Select","cursor":-1}""" to "invalid_cursor",
            """{"platform":"ios","query":"Select","cursor":1001}""" to "invalid_cursor",
        )
        for ((args, expected) in cases) {
            val result = search.run(json(args), call)
            assertTrue(result.isError)
            assertEquals(expected, result.backendCode)
        }
    }

    @Test
    fun fetchOnlyReturnsMarkdownFromTheDesignSystemOfTheChat() = runBlocking {
        val tools = documentationChatTools(
            search = { error("Unexpected search") },
            fetch = { project, url ->
                assertEquals("project", project)
                KnowledgeChunkDto(
                    url, "publication", if (url == "ours") system else "another", "1.0", "react", "page",
                    "install.md", "Install", "chunk", "source", 0, emptyList(), "yarn add example", "", emptyList(),
                )
            },
        )
        val fetch = tools.first { it.name == "documentation_fetch" }
        val call = DsToolCall(fetch.name, context)
        val result = fetch.run(json("""{"kbUrl":"ours"}"""), call)
        assertFalse(result.isError)
        val body = json(result.content)
        assertEquals("yarn add example", body.getValue("markdown").jsonPrimitive.content)
        assertEquals("install.md", body.getValue("pagePath").jsonPrimitive.content)
        val inaccessible = fetch.run(json("""{"kbUrl":"theirs"}"""), call)
        assertTrue(inaccessible.isError)
        assertEquals("NOT_FOUND", inaccessible.code)
        assertFalse("yarn add" in inaccessible.content)
    }

    private fun json(body: String) = Json.parseToJsonElement(body).jsonObject
}
