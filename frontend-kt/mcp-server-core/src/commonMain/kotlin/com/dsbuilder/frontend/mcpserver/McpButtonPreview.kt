package com.dsbuilder.frontend.mcpserver

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

@Serializable
internal data class ButtonPreview(
    val title: String? = null,
    val theme: String? = null,
    val mode: String? = null,
    val rows: List<PreviewProperty>? = null,
    val reason: String? = null,
)

@Serializable
internal data class PreviewProperty(val name: String, val states: JsonArray, val value: JsonElement?)

private val previewProperties = setOf(
    "height", "minHeight", "width", "minWidth", "maxWidth", "paddingTop", "paddingBottom", "paddingStart",
    "paddingEnd", "iconMargin", "valueMargin", "shape", "backgroundColor", "labelColor", "valueColor",
    "focusColor", "labelStyle",
)

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

internal suspend fun buttonPreview(arguments: JsonObject, payload: JsonObject, read: ReadTool): ButtonPreview? =
    try {
        val context = payload.getValue("context").jsonObject
        val scope = arguments.filterKeys { it == "designSystem" } + ("version" to context.getValue("version"))
        ButtonPreviewReader(read, scope, context).build(arguments, payload.getValue("data").jsonObject)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IllegalStateException) {
        unavailablePreview()
    } catch (_: IllegalArgumentException) {
        unavailablePreview()
    } catch (_: NoSuchElementException) {
        unavailablePreview()
    }

private fun unavailablePreview() = ButtonPreview(
    reason = "Не удалось прочитать данные предпросмотра этой конфигурации.",
)

private class ButtonPreviewReader(
    private val read: ReadTool,
    private val scope: Map<String, JsonElement>,
    private val context: JsonObject,
) {
    private val tokenValues = mutableMapOf<String, JsonElement?>()

    suspend fun build(arguments: JsonObject, data: JsonObject): ButtonPreview? {
        val buttons = page("components_list", args("name" to "Button", "platform" to "web"), limit = 1)
        val button = buttons.firstOrNull { it.text("name") == "Button" && it.text("platform") == "web" } ?: return null
        val component = args("componentId" to button.getValue("id"))
        val appearance = arguments.getValue("appearanceId")
        if (allItems("component_configurations_list", component).none { it["id"] == appearance }) return null
        val axes = query("component_variations_get", args("appearanceId" to appearance)).jsonArray
        val styles = allItems("component_styles_get", component).associate { it.getValue("id") to it.text("name") }
        val selected = data.getValue("selectedValueIds").jsonArray.toSet()
        val title = (
            listOf("Button") + axes.flatMap { axis ->
                axis.jsonObject.getValue("values").jsonArray.map { it.jsonObject }
                    .filter { it["id"] in selected }
                    .mapNotNull { it.text("displayName") ?: styles[it["styleId"]] ?: it.text("authoredId") }
            }
            ).joinToString(" · ")
        return themedPreview(title, arguments.text("previewTenantId"), data)
    }

    private suspend fun themedPreview(title: String, tenantId: String?, data: JsonObject): ButtonPreview {
        val tenants = if (tenantId == null) {
            page(
                "tenants_list",
                emptyMap(),
                2,
            )
        } else {
            allItems("tenants_list", emptyMap())
        }
        if (tenantId == null && tenants.size > 1) {
            return ButtonPreview(title, reason = "Для предпросмотра выберите тему через previewTenantId.")
        }
        val tenant = tenants.firstOrNull { tenantId == null || it.text("id") == tenantId }
            ?: return ButtonPreview(title, reason = "Тема для предпросмотра не найдена.")
        val id = tenant.getValue("id")
        val rows = data.getValue("propertyValues").jsonArray.map { it.jsonObject }.mapNotNull { property ->
            val name = property.text("propertyName") ?: return@mapNotNull null
            if (name !in previewProperties) return@mapNotNull null
            PreviewProperty(name, property.getValue("states").jsonArray, resolveProperty(property, name, id))
        }
        return if (rows.any { it.states.isEmpty() && it.value != null && it.value != JsonNull }) {
            ButtonPreview(title, tenant.text("name"), "light", rows)
        } else {
            ButtonPreview(title, reason = "Для выбранных вариаций нет значений предпросмотра Button.")
        }
    }

    private suspend fun resolveProperty(row: JsonObject, name: String, tenantId: JsonElement): JsonElement? {
        val tokenId = row.text("tokenId")
        if (tokenId != null) return webValue(tokenId, tenantId)
        val style = row.text("value")
        if (name != "labelStyle" || style == null) return row["value"]
        val tokenName = if (style.startsWith("screen-")) style else "screen-s.$style"
        return page("tokens_list", args("type" to "typography", "name" to tokenName), 1)
            .firstOrNull()?.text("id")?.let { webValue(it, tenantId) }
    }

    private suspend fun webValue(id: String, tenantId: JsonElement): JsonElement? {
        if (id in tokenValues) return tokenValues[id]
        val rows = query("token_values_get", args("tokenId" to id, "platform" to "web") + ("tenantId" to tenantId))
            .jsonArray.map { it.jsonObject }.filter { it.text("platform") == "web" && it["tenantId"] == tenantId }
        val value = (rows.find { it.text("mode") == "light" } ?: rows.find { it.text("mode") == null })?.get("value")
        val scalar = (value as? JsonArray)?.singleOrNull() ?: value
        tokenValues[id] = scalar
        return scalar
    }

    private suspend fun query(name: String, arguments: Map<String, JsonElement>): JsonElement {
        val result = read(name, JsonObject(scope + arguments))
        check(!result.isError)
        val envelope = Json.parseToJsonElement(result.body).jsonObject
        val actual = envelope.getValue("context").jsonObject
        check(contextFields.all { context[it] == actual[it] })
        return envelope["data"] ?: envelope
    }

    private suspend fun page(name: String, arguments: Map<String, JsonElement>, limit: Int): List<JsonObject> =
        query(name, arguments + ("limit" to JsonPrimitive(limit))).jsonObject.getValue("items").jsonArray
            .map { it.jsonObject }

    private suspend fun allItems(name: String, arguments: Map<String, JsonElement>): List<JsonObject> {
        val items = mutableListOf<JsonObject>()
        val seen = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val paging = args("limit" to JsonPrimitive(50)) + (cursor?.let { args("cursor" to it) } ?: emptyMap())
            val page = query(name, arguments + paging).jsonObject
            items += page.getValue("items").jsonArray.map { it.jsonObject }
            cursor = page.text("nextCursor")
            check(cursor == null || seen.add(cursor))
        } while (cursor != null)
        return items
    }

    private companion object {
        val contextFields = listOf("designSystemId", "version", "versionId", "draftId", "draftRevision")
        fun args(vararg pairs: Pair<String, String>): Map<String, JsonElement> =
            pairs.associate { (name, value) -> name to JsonPrimitive(value) }
        fun args(pair: Pair<String, JsonElement>): Map<String, JsonElement> = mapOf(pair)
    }
}
