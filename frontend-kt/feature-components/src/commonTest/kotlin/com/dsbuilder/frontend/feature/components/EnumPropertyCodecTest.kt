package com.dsbuilder.frontend.feature.components

import com.dsbuilder.frontend.feature.components.domain.codec.CommonConfig
import com.dsbuilder.frontend.feature.components.domain.codec.ConfigCodec
import com.dsbuilder.frontend.feature.components.domain.codec.ConfigCodecResult
import com.dsbuilder.frontend.feature.components.domain.codec.NativeConfig
import com.dsbuilder.frontend.feature.components.domain.codec.NativeProperty
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail

/** Значение свойства `enum` (рантайм-проп) проходит кодек без изменений, в том числе на пересечении вариаций. */
class EnumPropertyCodecTest {
    private val codec = ConfigCodec()

    /** Вариация `labelPlacement` вида `enum` и свойство `labelPlacement` типа `enum` с одним именем. */
    private val native = """
        {"props":{"labelPlacement":{"type":"enum","value":"outer"}},"view":{},
         "bindings":[
           {"name":"size","type":"enum","values":["xs","m"],"defaultValue":"m"},
           {"name":"labelPlacement","type":"enum","values":["outer","inner"],"defaultValue":"outer"}
         ],
         "variations":[
           {"id":"xs","binding":[{"name":"size","value":"xs"}],"props":{"height":{"type":"dimension","value":24}}},
           {"id":"xs.outer","binding":[{"name":"size","value":"xs"},{"name":"labelPlacement","value":"outer"}],
            "props":{"labelPlacement":{"type":"enum","value":"none"},"height":{"type":"dimension","value":500}}}
         ]}
    """.trimIndent()

    @Test
    fun anEnumValueOnAnIntersectionSurvivesBothDirections() {
        val common = decode(native)
        val intersection = common.variations.single { it.name == "labelPlacement" }.values
            .single { it.name == "outer" }
        assertEquals(listOf("size"), intersection.targets.orEmpty().single().properties.map { it.id })
        assertEquals(
            NativeProperty(type = "enum", value = JsonPrimitive("none")),
            intersection.properties.getValue("labelPlacement"),
        )

        val restored = encode(common)
        val variation = restored.variations.single { it.binding.orEmpty().size == 2 }
        assertEquals(
            listOf("size" to "xs", "labelPlacement" to "outer"),
            variation.binding.orEmpty().map { it.name to it.value.content },
        )
        val value = variation.props.getValue("labelPlacement")
        assertEquals("enum", value.type)
        assertEquals(JsonPrimitive("none"), value.value)
        assertNull(value.default)
        assertEquals(common, decode(restored))
    }

    @Test
    fun aVariationAndAPropertyWithOneNameStayApart() {
        val restored = encode(decode(native))

        val binding = restored.bindings.orEmpty().single { it.name == "labelPlacement" }
        assertEquals("enum", binding.type)
        assertEquals(setOf("outer", "inner"), binding.values.orEmpty().map { it.content }.toSet())
        assertEquals(NativeProperty(type = "enum", value = JsonPrimitive("outer")), restored.props["labelPlacement"])
        assertNull(restored.props.getValue("labelPlacement").default)
    }

    private fun decode(text: String): CommonConfig = when (val result = codec.decode(text)) {
        is ConfigCodecResult.Success -> result.value
        is ConfigCodecResult.Failure -> fail("decode отказал — ${result.reason.message}")
    }

    private fun decode(config: NativeConfig): CommonConfig = when (val result = codec.decode(config)) {
        is ConfigCodecResult.Success -> result.value
        is ConfigCodecResult.Failure -> fail("decode отказал — ${result.reason.message}")
    }

    private fun encode(config: CommonConfig): NativeConfig = when (val result = codec.encode(config)) {
        is ConfigCodecResult.Success -> result.value
        is ConfigCodecResult.Failure -> fail("encode отказал — ${result.reason.message}")
    }
}
