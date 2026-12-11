package com.dsbuilder.frontend.feature.docs.domain

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.commonmark.CommonMarkFlavourDescriptor
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser

internal sealed interface LinkRewrite {
    data object Keep : LinkRewrite

    data class Replace(val destination: String) : LinkRewrite

    data class Reject(val reason: String) : LinkRewrite
}

internal object MarkdownLocalLinks {
    private val containers = setOf(
        MarkdownElementTypes.MARKDOWN_FILE,
        MarkdownElementTypes.BLOCK_QUOTE,
        MarkdownElementTypes.UNORDERED_LIST,
        MarkdownElementTypes.ORDERED_LIST,
        MarkdownElementTypes.LIST_ITEM,
    )
    private val ticks = Regex("`+")

    // CommonMark permits a backslash before any ASCII punctuation character.
    private val escapedPunctuation = Regex("""\\([!-/:-@\[-`{-~])""")
    private val delimiters = Regex("""[\\()<>&]""")
    private val external = listOf("http://", "https://", "mailto:")
    private const val TITLE = """(?:"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\((?:\\.|[^()\\])*\))"""
    private val angledPath = Regex("""<(?:\\.|[^<>\\\r\n])*>""")
    private val inlineEnd = Regex("(?:\\s+$TITLE)?\\s*\\)")
    private val definitionEnd = Regex("(?:[ \\t]+$TITLE)?[ \\t]*\\r?$", RegexOption.MULTILINE)

    /** The rule sees only local paths. Query strings, fragments and Markdown formatting are retained. */
    fun rewrite(markdown: String, rule: (destination: String) -> LinkRewrite): String = buildString {
        val parser = MarkdownParser(CommonMarkFlavourDescriptor(), cancellationToken = CancellationToken.NonCancellable)
        // The block parser expects LF. Keep offsets aligned with the original text, including CRLF.
        val blockSource = markdown.replace("\r\n", " \n").replace('\r', '\n')
        val root = parser.parse(MarkdownElementTypes.MARKDOWN_FILE, blockSource, parseInlines = false, baseOffset = 0)
        fun appendBlock(node: ASTNode) {
            when (node.type) {
                in containers -> node.children.forEach(::appendBlock)
                MarkdownElementTypes.CODE_FENCE, MarkdownElementTypes.CODE_BLOCK ->
                    append(markdown, node.startOffset, node.endOffset)
                else -> append(rewriteParagraph(markdown.substring(node.startOffset, node.endOffset), rule))
            }
        }
        appendBlock(root)
    }

    private fun rewriteParagraph(text: String, rule: (String) -> LinkRewrite): String = buildString {
        val brackets = mutableListOf<Int>()
        var index = 0
        var copied = 0
        while (index < text.length) {
            when (text[index]) {
                '\\' -> index += 2
                '`' -> index = afterCodeSpan(text, index)
                '[' -> brackets.add(index++)
                ']' -> {
                    val opening = brackets.removeLastOrNull()
                    val link = opening?.let { destination(text, it, index) }
                    if (link == null) {
                        index++
                    } else {
                        append(text, copied, link.start)
                        append(rewriteDestination(text.substring(link.start, link.end), rule))
                        copied = link.end
                        index = link.afterLink
                    }
                }
                else -> index++
            }
        }
        append(text, copied, text.length)
    }

    private fun afterCodeSpan(text: String, start: Int): Int {
        val runs = ticks.findAll(text, start).iterator()
        val opening = runs.next()
        val closing = runs.asSequence().firstOrNull { it.value.length == opening.value.length }
        return (closing ?: opening).range.last + 1
    }

    private data class Destination(val start: Int, val end: Int, val afterLink: Int)

    private fun destination(text: String, opening: Int, closing: Int): Destination? {
        val tail = when (text.getOrNull(closing + 1)) {
            '(' -> inlineEnd
            ':' -> definitionEnd.takeIf { atDefinitionStart(text, opening) }
            else -> null
        } ?: return null
        var start = closing + 2
        while (text.getOrNull(start)?.isWhitespace() == true) start++
        val angled = text.getOrNull(start) == '<'
        val end = if (angled) angledPath.matchAt(text, start)?.range?.last else barePathEnd(text, start)
        end ?: return null
        return tail.matchAt(text, if (angled) end + 1 else end)?.let {
            Destination(if (angled) start + 1 else start, end, it.range.last + 1)
        }
    }

    private fun atDefinitionStart(text: String, opening: Int): Boolean {
        val lineStart = text.lastIndexOf('\n', opening - 1) + 1
        return opening - lineStart <= 3 && (lineStart until opening).all { text[it] == ' ' }
    }

    private fun barePathEnd(text: String, start: Int): Int? {
        var index = start
        var depth = 0
        while (index < text.length) {
            val char = text[index]
            if (char.isWhitespace() || (char == ')' && depth == 0)) break
            when (char) {
                '(' -> depth++
                ')' -> depth--
                '\\' -> if (index + 1 < text.length) index++
            }
            index++
        }
        return index.takeIf { depth == 0 }
    }

    private fun rewriteDestination(destination: String, rule: (String) -> LinkRewrite): String {
        val head = destination.substringBefore('#').substringBefore('?')
        // An escaped query or fragment separator belongs to the suffix in the Markdown source.
        val escapedSeparator = head.length < destination.length && head.takeLastWhile { it == '\\' }.length % 2 == 1
        val rawPath = if (escapedSeparator) head.dropLast(1) else head
        val path = escapedPunctuation.replace(rawPath) { it.groupValues[1] }
        if (path.isEmpty() || external.any { path.startsWith(it, ignoreCase = true) }) return destination
        return when (val decision = rule(path)) {
            LinkRewrite.Keep -> destination
            is LinkRewrite.Replace -> {
                val replacement = if (rawPath == path) {
                    decision.destination
                } else {
                    delimiters.replace(decision.destination) { "\\${it.value}" }
                }
                replacement + destination.substring(rawPath.length)
            }
            is LinkRewrite.Reject -> throw IllegalArgumentException("${decision.reason}: $destination")
        }
    }
}
