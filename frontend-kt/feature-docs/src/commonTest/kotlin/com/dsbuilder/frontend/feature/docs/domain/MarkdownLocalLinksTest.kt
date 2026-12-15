package com.dsbuilder.frontend.feature.docs.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MarkdownLocalLinksTest {
    @Test
    fun rewritesOnlyDestinationsIncludingImagesInsideLinksAndReferenceDefinitions() {
        val source = "[![preview](assets/a(2).png)](guide.md)\r\n" +
            "[caption][diagram]\r\n  [diagram]: <assets/two words.png> \"title\"\r\n"
        val visited = mutableListOf<String>()
        val actual = MarkdownLocalLinks.rewrite(source) { path ->
            visited += path
            if (path == "guide.md") LinkRewrite.Keep else LinkRewrite.Replace("../$path")
        }

        assertEquals(listOf("assets/a(2).png", "guide.md", "assets/two words.png"), visited)
        assertEquals(source.replace("assets/", "../assets/"), actual)
    }

    @Test
    fun retainsQueryFragmentAndTitleVerbatimAndSkipsNonFileDestinations() {
        val source = "[asset](a.svg?size=2#blue 'icon') [section](#a) [reload](?mode=2) " +
            "[http](http://a) [secure](HTTPS://a/b?q#s) [mail](mailto:a@b.c)"
        val actual = MarkdownLocalLinks.rewrite(source) { path ->
            assertEquals("a.svg", path)
            LinkRewrite.Replace("../assets/a.svg")
        }
        assertEquals(source.replace("(a.svg", "(../assets/a.svg"), actual)
    }

    @Test
    fun preservesFencesAndCodeSpansWithMatchingDelimiterLengths() {
        val source = """
            ``use ` [x](code.md)`` [ok](live.md)
            `[x](code.md)
            [y](code.md)` [ok](live.md)
            ````markdown
            ```
            [x](code.md)
            [ref]: code.md
            ````
              ~~~text
            [x](code.md)
              ~~~~
            [ok](live.md)
            ```unclosed
            [x](code.md)
        """.trimIndent()
        assertEquals(
            source.replace("live.md", "next.md"),
            MarkdownLocalLinks.rewrite(source) { path ->
                assertEquals("live.md", path)
                LinkRewrite.Replace("next.md")
            },
        )
    }

    @Test
    fun preservesFencesInQuotesAndListsAndRewritesLinksAfterTheContainerEnds() {
        val source = """
            > ~~~markdown
            > [example](missing.md)
            > ~~~~
            > [quoted](live.md)

            1. Outer item
               > > ````markdown
               > > ```
               > > ![example](missing.png)
               > > ````
               > > [nested](live.md)

            - ~~~
              [example](missing.md)
            - [next item](live.md)

            > ~~~
            > [example](missing.md)
            [outside](live.md)
        """.trimIndent()
        for (markdown in listOf(source, source.replace("\n", "\r\n"))) {
            assertEquals(
                markdown.replace("live.md", "updated.md"),
                MarkdownLocalLinks.rewrite(markdown) { path ->
                    assertEquals("live.md", path)
                    LinkRewrite.Replace("updated.md")
                },
            )
        }
    }

    @Test
    fun ignoresEscapedOpenersAndIncompleteLinksButRewritesAfterUnmatchedBackticks() {
        val source = "\\[literal](code.md) [incomplete](code.md `tick [ok](live.md)"
        assertEquals(
            source.replace("live.md", "next.md"),
            MarkdownLocalLinks.rewrite(source) { path ->
                assertEquals("live.md", path)
                LinkRewrite.Replace("next.md")
            },
        )
    }

    @Test
    fun handlesEscapedPunctuationInTheResolvedAndRewrittenPaths() {
        val source = """![diagram](assets/step\(1\).png\?size=2#active)"""
        val actual = MarkdownLocalLinks.rewrite(source) { path ->
            assertEquals("assets/step(1).png", path)
            LinkRewrite.Replace("../../assets/core/step(1).png")
        }
        assertEquals(source.replace("assets/", "../../assets/core/"), actual)
    }

    @Test
    fun absoluteAndEscapingPathsArePassedToTheRuleForValidation() {
        val source = "[root](/root.png) ![](C:/root.png) [up](../../up.md)"
        val visited = mutableListOf<String>()
        assertEquals(
            source,
            MarkdownLocalLinks.rewrite(source) { path ->
                visited += path
                LinkRewrite.Keep
            },
        )
        assertEquals(listOf("/root.png", "C:/root.png", "../../up.md"), visited)
    }

    @Test
    fun rejectionIncludesOriginalDestinationAndReason() {
        val error = assertFailsWith<IllegalArgumentException> {
            MarkdownLocalLinks.rewrite("[x](../missing.png?query#fragment)") {
                LinkRewrite.Reject("Missing target in buttons.md")
            }
        }
        assertTrue(error.message.orEmpty().contains("../missing.png?query#fragment"))
        assertTrue(error.message.orEmpty().contains("Missing target in buttons.md"))
    }
}
