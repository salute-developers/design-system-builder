package com.dsbuilder.frontend.feature.docs

import com.dsbuilder.frontend.feature.docs.domain.NavigationNode
import com.dsbuilder.frontend.feature.docs.domain.PathBasedDocsMerger
import com.dsbuilder.frontend.feature.docs.domain.Source
import com.dsbuilder.frontend.feature.docs.domain.Structure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PathBasedDocsMergerTest {
    @Test
    fun userGroupSubjectsTakePriorityForMergedPagesEvenAcrossGroups() {
        val coreSubjects = listOf("components.button")
        val groupSubjects = listOf("components.special")
        val page = NavigationNode(title = "Button", path = "button.md", subjects = coreSubjects)
        val sibling = page.copy(title = "Other", path = "other.md")
        val core = Structure("1.0", listOf(NavigationNode(title = "Group", items = listOf(page, sibling))))
        fun merge(userGroup: String, groupTags: List<String>?, pageTags: List<String>?): List<List<String>> {
            val userPage = page.copy(subjects = pageTags)
            val user = Structure("1.0", listOf(NavigationNode(userGroup, groupTags, items = listOf(userPage))))
            return PathBasedDocsMerger.merge(core, user).navigation.single().items.map { it.subjects }
        }
        assertEquals(listOf(groupSubjects, coreSubjects), merge("Group", groupSubjects, null))
        assertEquals(listOf(groupSubjects, coreSubjects), merge("Moved", groupSubjects, null))
        assertEquals(listOf(emptyList(), coreSubjects), merge("Moved", groupSubjects, emptyList()))
        assertEquals(listOf(coreSubjects, coreSubjects), merge("Group", null, null))
    }

    @Test
    fun hiddenUserGroupDoesNotOverridePagesOutsideTheGroup() {
        val page = NavigationNode(title = "Button", path = "components/button.md")
        val core = Structure("1.0", listOf(page))
        val user = Structure("1.0", listOf(NavigationNode(title = "Drafts", hidden = true, items = listOf(page))))
        val visible = PathBasedDocsMerger.merge(core, user).navigation.single()
        assertEquals(listOf(Source.Core), visible.contentRefs.map { it.source })
    }

    @Test
    fun pageOverridesFollowPathsAcrossGroupsAndKeepUnrelatedPagesWithTheSameTitle() {
        val core = Structure(
            "1.0",
            listOf(
                NavigationNode(
                    title = "Core",
                    items = listOf(
                        NavigationNode(title = "Button", path = "button.md"),
                    ),
                ),
            ),
        )
        val user = Structure(
            "1.0",
            listOf(
                NavigationNode(title = "Updates", items = listOf(NavigationNode(title = "Кнопка", path = "button.md"))),
                NavigationNode(title = "Core", items = listOf(NavigationNode(title = "Button", path = "example.md"))),
            ),
        )

        val resolved = PathBasedDocsMerger.merge(core, user).navigation
        val pages = resolved.single().items
        assertEquals(listOf("Кнопка", "Button"), pages.map { it.title })
        assertEquals(listOf(Source.Core, Source.User), pages.first().contentRefs.map { it.source })
        assertEquals("content/user/example.md", pages.last().contentRefs.single().path)
    }

    @Test
    fun duplicatePagePathsFailForEitherLayer() {
        val page = NavigationNode("Button", path = "button.md")
        val duplicate = Structure("1.0", listOf(page, page.copy(title = "Other")))
        val empty = Structure("1.0", emptyList())
        for ((core, user) in listOf(duplicate to empty, empty to duplicate)) {
            val error = assertFailsWith<IllegalArgumentException> { PathBasedDocsMerger.merge(core, user) }
            assertEquals("Duplicate page path in documentation structure: button.md", error.message)
        }
    }
}
