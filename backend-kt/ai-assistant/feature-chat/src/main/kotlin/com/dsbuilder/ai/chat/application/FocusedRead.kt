package com.dsbuilder.ai.chat.application

import com.dsbuilder.ai.chat.domain.ScreenComponent
import com.dsbuilder.ai.chat.domain.ToolCall
import com.dsbuilder.ai.chat.domain.ToolResult
import com.dsbuilder.ai.chat.domain.documentationPlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun ToolCall.publicationKey(): String? {
    if (name != "documentation_search") return null
    return (arguments["platform"] as? JsonPrimitive)?.contentOrNull?.let(::documentationPlatform)
}

/**
 * Модель сообщает цель чтения в аргументах. Перед переходом к текстовому ответу
 * сверяем выбор и данные инструмента. История клиента не подтверждает выбор.
 */
internal class FocusedRead private constructor(
    private val appearance: JsonPrimitive,
    private val styles: Set<JsonPrimitive>,
) {
    private var stylesByValue = emptyMap<JsonElement?, JsonElement?>()

    fun hasRequestedTokens(call: ToolCall, result: ToolResult): Boolean {
        if (result.isError || call.arguments["appearanceId"] != appearance) return false
        return when (call.name) {
            "component_variations_get", "component_editor_get" -> {
                val data = result.json()
                val axes = data as? JsonArray ?: (data as? JsonObject)?.get("axes") as? JsonArray
                stylesByValue = axes.orEmpty().filterIsInstance<JsonObject>()
                    .flatMap { (it["values"] as? JsonArray).orEmpty() }
                    .filterIsInstance<JsonObject>()
                    .associate { it["id"] to it["styleId"] }
                false
            }
            "component_config_get" -> call.arguments["previewTokensOnly"] == JsonPrimitive(true) &&
                matchesSelection(call.arguments) && hasTokenNames(call.arguments, result)
            else -> false
        }
    }

    private fun ToolResult.json() = runCatching { Json.parseToJsonElement(content) }.getOrNull()

    private fun matchesSelection(arguments: JsonObject): Boolean {
        val selected = arguments["selectedStyleIds"] as? JsonArray
        val ids = arguments["selectedValueIds"] as? JsonArray
        return selected?.toSet() == styles || ids?.map(stylesByValue::get)?.toSet() == styles
    }

    private fun hasTokenNames(arguments: JsonObject, result: ToolResult): Boolean {
        val requested = (arguments["propertyNames"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: return false
        val rows = (result.json() as? JsonObject)?.takeIf { it["appearanceId"] == appearance }
            ?.get("propertyValues") as? JsonArray ?: return false
        val base = rows.filterIsInstance<JsonObject>()
            .filter { (it["states"] as? JsonArray).isNullOrEmpty() }
            .groupBy { it["propertyName"] }
        return requested.all { name ->
            val token = base[name]?.singleOrNull()?.get("tokenName") as? JsonPrimitive
            token?.takeIf { it.isString }?.content?.isNotBlank() == true
        }
    }

    companion object {
        fun from(component: ScreenComponent?): FocusedRead? {
            val appearance = component?.appearanceId ?: return null
            val selected = component.selectedValues.takeIf { it.isNotEmpty() } ?: return null
            val styles = (selected + component.previewDefaults).map { JsonPrimitive(it.styleId) }.toSet()
            return FocusedRead(JsonPrimitive(appearance), styles)
        }
    }
}
