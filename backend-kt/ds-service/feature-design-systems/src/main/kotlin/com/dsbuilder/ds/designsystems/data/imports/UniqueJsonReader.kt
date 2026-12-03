package com.dsbuilder.ds.designsystems.data.imports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Отклоняет повторные ключи и чрезмерную вложенность до построения JSON-модели. */
internal class UniqueJsonReader(private val text: String) {
    private var offset = 0

    fun read(): JsonElement {
        value(0)
        space()
        require(offset == text.length) { "Unexpected trailing JSON" }
        return Json.parseToJsonElement(text)
    }

    private fun space() {
        while (offset < text.length && text[offset] in " \t\r\n") offset++
    }

    private fun string(): String {
        val start = offset++
        while (offset < text.length) {
            when (text[offset++]) {
                '\\' -> offset++
                '"' -> return Json.decodeFromString<String>(text.substring(start, offset))
            }
        }
        error("Unterminated JSON string")
    }

    private fun value(depth: Int) {
        require(depth < 128) { "JSON nesting limit" }
        space()
        require(offset < text.length)
        when (text[offset]) {
            '{' -> objectValue(depth)
            '[' -> {
                offset++
                space()
                if (offset < text.length && text[offset] != ']') {
                    value(depth + 1)
                    space()
                    while (offset < text.length && text[offset] == ',') {
                        offset++
                        value(depth + 1)
                        space()
                    }
                }
                require(offset < text.length && text[offset++] == ']')
            }
            '"' -> string()
            else -> {
                val start = offset
                while (offset < text.length && text[offset] !in ",]} \t\r\n") offset++
                require(start < offset)
            }
        }
    }

    private fun objectValue(depth: Int) {
        offset++
        space()
        val keys = hashSetOf<String>()
        if (offset < text.length && text[offset] != '}') {
            while (true) {
                space()
                require(offset < text.length && text[offset] == '"')
                require(keys.add(string())) { "Duplicate JSON key" }
                space()
                require(offset < text.length && text[offset++] == ':')
                value(depth + 1)
                space()
                if (offset >= text.length || text[offset] != ',') break
                offset++
            }
        }
        require(offset < text.length && text[offset++] == '}')
    }
}
