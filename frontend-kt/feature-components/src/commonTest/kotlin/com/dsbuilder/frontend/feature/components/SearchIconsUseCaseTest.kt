package com.dsbuilder.frontend.feature.components

import com.dsbuilder.frontend.core.application.ContextResolver
import com.dsbuilder.frontend.core.application.ContextSource
import com.dsbuilder.frontend.core.application.ContextSourceResult
import com.dsbuilder.frontend.core.application.RuntimeRequest
import com.dsbuilder.frontend.core.domain.CredentialEnvName
import com.dsbuilder.frontend.core.domain.DesignSystemId
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectContext
import com.dsbuilder.frontend.core.domain.ProjectId
import com.dsbuilder.frontend.feature.components.application.CatalogRead
import com.dsbuilder.frontend.feature.components.application.ComponentReadResult
import com.dsbuilder.frontend.feature.components.application.IconSearchQuery
import com.dsbuilder.frontend.feature.components.application.SearchIconsUseCase
import com.dsbuilder.frontend.feature.components.domain.icons.CatalogIcon
import com.dsbuilder.frontend.feature.components.domain.icons.IconCatalog
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SearchIconsUseCaseTest {
    private val exact = CatalogIcon("Close", "close", "none", null, emptyList(), listOf(24, 16))
    private val catalog = IconCatalog(
        "https://assets",
        listOf(
            exact.copy(name = "CloseMore", legacyKey = "close.more"),
            exact.copy(name = "Cancel", legacyKey = "cancel", aliases = listOf("Close"), category = "Action"),
            exact.copy(name = "Another", legacyKey = "another.close", style = "fill", sizes = listOf(36)),
            exact,
        ),
    )

    @Test
    fun ranksBeforeTruncationAndKeepsTotal() = runTest {
        val context = ProjectContext(ProjectId("p"), DesignSystemId("ds"), CredentialEnvName("KEY"), "/config")
        val resolver = ContextResolver(listOf(ContextSource { ContextSourceResult.Found(context) }))
        val search = SearchIconsUseCase(resolver, { ProjectApiUrl("https://example.com") }) { _, project ->
            assertEquals("p", project)
            CatalogRead.Loaded(catalog)
        }
        val result = search.execute(IconSearchQuery(" CLOSE ", limit = 3), RuntimeRequest())
        val response = assertIs<ComponentReadResult.Success>(result).value.jsonObject
        assertEquals("4", response["total"].toString())
        val items = response.getValue("items").jsonArray
        assertEquals(
            listOf("Close", "Cancel", "Another"),
            items.map { it.jsonObject.getValue("name").jsonPrimitive.content },
        )
        val variants = items.first().jsonObject.getValue("variants").jsonArray
        assertEquals(
            listOf("close.16", "close.24"),
            variants.map { it.jsonObject.getValue("value").jsonPrimitive.content },
        )
    }

    @Test
    fun rejectsLocalParentSegmentBeforeReadingCatalog() = runTest {
        val context = ProjectContext(ProjectId(".."), DesignSystemId("ds"), CredentialEnvName("KEY"), "/config")
        val resolver = ContextResolver(listOf(ContextSource { ContextSourceResult.Found(context) }))
        val search = SearchIconsUseCase(resolver, { ProjectApiUrl("https://api.test") }) { _, _ -> error("No request") }
        val result = search.execute(IconSearchQuery("close"), RuntimeRequest())
        assertEquals("INVALID_CONTEXT", assertIs<ComponentReadResult.Failed>(result).code.name)
    }

    @Test
    fun explicitProjectDoesNotReadWorkspaceEnvironment() = runTest {
        val resolver = ContextResolver(listOf(ContextSource { error("Unexpected workspace access") }))
        val search = SearchIconsUseCase(resolver, { ProjectApiUrl("https://api.test") }) { _, project ->
            assertEquals("explicit", project)
            CatalogRead.Loaded(catalog)
        }
        val result = search.execute(IconSearchQuery("close", projectId = "explicit"), RuntimeRequest())
        assertIs<ComponentReadResult.Success>(result)
    }

    @Test
    fun filtersMustAllMatch() {
        assertEquals("Cancel", catalog.search("close", 24, "none", "Action").single().name)
        assertEquals(emptyList(), catalog.search("close", 36, "none", null))
        assertEquals(emptyList(), catalog.search("close", null, "fill", "Action"))
        assertEquals(emptyList(), catalog.search("missing", null, null, null))
    }
}
