package com.dsbuilder.ds.core.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class TokenValueShapeTest {
    @Test
    fun `single values preserve contents and units without parsing strings`() {
        listOf(
            "\"#FFCF70FF\"",
            "\"120px\"",
            "\"[neutral.50.100][0.5]\"",
            "\"{\\\"value\\\":120}\"",
            "\" \"",
            "{}",
            """{"value":120,"unit":"dp"}""",
            """{"fontFamily":"Example","fontSize":{"value":16,"unit":"sp"},"weights":[400,700]}""",
        ).forEach { source ->
            val input = Json.parseToJsonElement(source)
            val result = TokenValueShape.canonical(input)
            assertEquals(JsonArray(listOf(input)), result, source)
            assertEquals(result, TokenValueShape.canonical(result), source)
        }
    }

    @Test
    fun `arrays retain layers and ordering without another wrapper`() {
        listOf(
            "[]",
            """["120px"]""",
            """[{"kind":"color","background":"#fff"},{"kind":"linear","colors":["#fff","#000"]}]""",
            """[{"x":0,"y":1,"blur":2,"color":"#000"},{"x":3,"y":4,"blur":5,"color":"#fff"}]""",
            """[["nested"],{"value":[1,2]},null]""",
        ).forEach { source ->
            val input = Json.parseToJsonElement(source)
            assertSame(input, TokenValueShape.canonical(input), source)
            assertSame(input, TokenValueShape.canonical(TokenValueShape.canonical(input)), source)
        }
    }

    @Test
    fun `absence empty strings and unsupported primitives are unchanged`() {
        listOf(null, JsonNull, JsonPrimitive(""), JsonPrimitive(0), JsonPrimitive(0.5), JsonPrimitive(true))
            .forEach { input -> assertSame(input, TokenValueShape.canonical(input)) }
    }
}
