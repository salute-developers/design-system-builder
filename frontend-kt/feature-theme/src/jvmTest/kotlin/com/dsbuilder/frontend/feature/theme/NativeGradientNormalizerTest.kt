package com.dsbuilder.frontend.feature.theme

import com.dsbuilder.frontend.feature.theme.domain.NativeGradientNormalizer
import com.dsbuilder.frontend.feature.theme.domain.NativeGradientPlatform
import com.dsbuilder.frontend.feature.theme.domain.NormalizedStop
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/** Нормализация по общим тестовым векторам, которые проверяет и клиент (`js/apps/client`). */
class NativeGradientNormalizerTest {
    private val vectors: JsonObject = Json.parseToJsonElement(
        requireNotNull(javaClass.classLoader.getResource(VECTORS)) { "Нет ресурса $VECTORS" }.readText(),
    ).jsonObject

    @Test
    fun layersMatchSharedVectors() {
        val cases = vectors.getValue("layers").jsonArray
        assertTrue(cases.isNotEmpty())
        cases.forEach { case ->
            val obj = case.jsonObject
            val name = obj.getValue("name").jsonPrimitive.content
            val platform = NativeGradientPlatform.valueOf(obj.getValue("platform").jsonPrimitive.content.uppercase())
            val actual = NativeGradientNormalizer.normalize(platform, obj.getValue("input"))
            assertJsonClose(obj.getValue("expected"), actual, name)
        }
    }

    @Test
    fun stopsMatchSharedVectors() {
        vectors.getValue("stops").jsonArray.forEach { case ->
            val obj = case.jsonObject
            val name = obj.getValue("name").jsonPrimitive.content
            val actual = NativeGradientNormalizer.clipStops(obj.getValue("input").jsonArray.map(::stop))
            val expected = obj.getValue("expected").jsonArray.map(::stop)
            assertEquals(expected.size, actual.size, name)
            expected.zip(actual).forEach { (e, a) ->
                assertColorClose(e.color, a.color, name)
                assertTrue(abs(e.position - a.position) < TOLERANCE, "$name: ${e.position} != ${a.position}")
            }
        }
    }

    @Test
    fun nonArrayValueIsUnchanged() {
        val value = JsonPrimitive("#FFFFFF")
        assertEquals(value, NativeGradientNormalizer.normalize(NativeGradientPlatform.IOS, value))
    }

    private fun stop(element: JsonElement): NormalizedStop = element.jsonObject.let {
        NormalizedStop(it.getValue("color").jsonPrimitive.content, it.getValue("position").jsonPrimitive.double)
    }

    private fun assertJsonClose(expected: JsonElement, actual: JsonElement, path: String) {
        when (expected) {
            is JsonObject -> {
                val obj = actual as? JsonObject ?: fail("$path: ожидался объект, получено $actual")
                assertEquals(expected.keys, obj.keys, path)
                expected.forEach { (key, value) -> assertJsonClose(value, obj.getValue(key), "$path.$key") }
            }
            is JsonArray -> {
                val array = actual as? JsonArray ?: fail("$path: ожидался массив, получено $actual")
                assertEquals(expected.size, array.size, path)
                expected.forEachIndexed { i, value -> assertJsonClose(value, array[i], "$path[$i]") }
            }
            is JsonPrimitive -> if (expected.isString) {
                assertColorClose(expected.content, (actual as JsonPrimitive).content, path)
            } else {
                val a = (actual as JsonPrimitive).double
                assertTrue(abs(expected.double - a) < TOLERANCE, "$path: ${expected.double} != $a")
            }
        }
    }

    /** Цвета `#RRGGBBAA` равны с точностью до единицы канала, остальные строки — точно. */
    private fun assertColorClose(expected: String, actual: String, path: String) {
        val e = channels(expected)
        val a = channels(actual)
        if (e == null || a == null) return assertEquals(expected, actual, path)
        assertTrue(e.zip(a).all { (x, y) -> abs(x - y) <= 1 }, "$path: $expected != $actual")
    }

    private fun channels(color: String): List<Int>? =
        color.takeIf { HEX8.matches(it) }?.drop(1)?.chunked(2)?.map { it.toInt(16) }

    private companion object {
        val HEX8 = Regex("^#[0-9A-Fa-f]{8}$")
        const val VECTORS = "native-gradient-normalization-vectors.json"
        const val TOLERANCE = 1e-6
    }
}
