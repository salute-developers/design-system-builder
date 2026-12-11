package com.dsbuilder.ds.components.domain

import com.dsbuilder.ds.components.data.CorePropRecord
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** Локальная копия таблицы примеров правил вариаций из `js/cli`. */
class VariationCoreRulesTest {
    private val fixtureText = requireNotNull(javaClass.getResourceAsStream("/variation-core-rules.json"))
        .bufferedReader().use { it.readText() }

    @Test
    fun `the rule matches every example of the shared table`() {
        val cases = Json.parseToJsonElement(fixtureText).jsonObject.getValue("cases").jsonArray
        cases.forEach { element ->
            val case = element.jsonObject
            val name = case.getValue("name").jsonPrimitive.content
            val core = (case["coreProps"] as? JsonArray)?.let { props ->
                // INFO: Тот же разбор, что у `core_props` снимка релиза.
                CoreComponentProps(
                    CorePropRecord.decode(props.toString()).associateBy { it.name },
                    case.getValue("runtimeKeys").jsonArray.map { it.jsonPrimitive.content }.toSet(),
                )
            }
            val variation = case.getValue("variation").jsonObject
            val actual = VariationCoreRules.problem(
                core,
                variation.getValue("name").jsonPrimitive.content,
                variation.getValue("styles").jsonArray.map { it.jsonPrimitive.content },
            )
            assertEquals(expected(case["expected"]), actual, name)
        }
    }

    private fun expected(value: JsonElement?): VariationCoreProblem? {
        if (value == null || value is JsonNull) return null
        val item = value as JsonObject
        val coreProp = item.getValue("coreProp").jsonPrimitive.content
        return when (item.getValue("kind").jsonPrimitive.content) {
            "reserved" -> VariationCoreProblem.Reserved(coreProp)
            "boolean" -> VariationCoreProblem.BooleanNotFlag(coreProp)
            else -> VariationCoreProblem.ValuesOutside(
                coreProp,
                item.getValue("styles").jsonArray.map { it.jsonPrimitive.content },
                item.getValue("allowed").jsonArray.map { it.jsonPrimitive.content },
            )
        }
    }
}
