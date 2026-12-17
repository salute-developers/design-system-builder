package com.dsbuilder.ai.chat.application

import com.dsbuilder.ai.chat.domain.ChatRole
import com.dsbuilder.ai.chat.domain.ToolCall
import com.dsbuilder.ai.chat.domain.ToolResult
import com.dsbuilder.ai.chat.domain.documentationPlatform
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Короткий ответ допустим только для одного явно ограниченного чтения. Решение о вызове
 * инструмента остаётся за моделью. Неизвестные уточнения оставляют ей и следующие шаги.
 */
internal fun interface FocusedRead {
    fun answer(call: ToolCall, result: ToolResult): String?

    companion object {
        private val word = Regex("[\\p{L}\\p{N}]+")
        private val common = setOf(
            "покажи", "покажите", "дай", "выведи", "какие", "как", "мне", "нужно", "пожалуйста",
            "и", "у", "в", "для", "на", "к", "под", "этой", "эту", "этого", "текущей", "выбранной",
            "неё", "нее", "её", "ее", "него", "его", "нашу", "нашей",
        )
        private val integration = setOf(
            "подключить", "подключение", "интегрировать", "интеграция", "встроить", "дизайн",
            "систему", "системы", "дс", "приложение", "приложении", "приложению", "пример", "кода", "проект",
            "дизайнсистему", "интеграции", "документации", "из", "инструкция", "по", "подключению",
        )
        private val platforms = mapOf(
            "swiftui" to "iOS",
            "react" to "React",
            "compose" to "Compose",
            "android-view" to "Android XML",
        )
        private val componentNames = mapOf("кнопки" to "button", "кнопка" to "button")
        private val shape = setOf("форма", "формы", "форму", "shape")
        private val typography = setOf("типографика", "типографики", "типографику", "labelstyle")
        private val tokens = shape + typography + setOf(
            "токены", "токенов", "токена", "имена", "названия", "компонента", "размера",
        )

        fun from(command: ChatTurnCommand): FocusedRead? {
            val text = command.messages.lastOrNull()?.takeIf { it.role == ChatRole.USER }?.text ?: return null
            val terms = word.findAll(text.lowercase())
                .map { componentNames[it.value] ?: it.value }
                .toSet() - common
            val platform = (terms - integration).map(::documentationPlatform).distinct().singleOrNull()
            platforms[platform]?.let { label ->
                return FocusedRead { call, result ->
                    label.takeIf { result.code == "NOT_FOUND" && call.publicationKey() == platform }
                        ?.let { "В документации этой дизайн-системы нет подтверждённого примера для $it." }
                }
            }
            return previewRead(command, terms)
        }

        private fun previewRead(command: ChatTurnCommand, terms: Set<String>): FocusedRead? {
            val component = command.context?.component ?: return null
            val appearance = component.appearanceId ?: return null
            val selection = component.selectedValues + component.previewDefaults
            val names = selection.mapNotNull { it.value?.lowercase() } + component.name.orEmpty().lowercase()
            return selection.takeIf { it.isNotEmpty() }
                ?.takeIf { terms.any(shape::contains) && terms.any(typography::contains) }
                ?.takeIf { (terms - tokens - names).isEmpty() }
                ?.let { values ->
                    PreviewTokens(JsonPrimitive(appearance), values.map { JsonPrimitive(it.styleId) }.toSet())
                }
        }
    }
}

internal fun ToolCall.publicationKey(): String? {
    if (name != "documentation_search") return null
    return (arguments["platform"] as? JsonPrimitive)?.contentOrNull?.let(::documentationPlatform)
}

private class PreviewTokens(
    private val appearance: JsonPrimitive,
    private val styles: Set<JsonPrimitive>,
) : FocusedRead {
    // Только данные чтений текущего хода и той же конфигурации. История клиента не доказывает выбор.
    private var stylesByValue = emptyMap<JsonElement?, JsonElement?>()

    override fun answer(call: ToolCall, result: ToolResult): String? {
        if (result.isError || call.arguments["appearanceId"] != appearance) return null
        return when (call.name) {
            "component_variations_get", "component_editor_get" -> {
                val data = result.json()
                val axes = data as? JsonArray ?: (data as? JsonObject)?.get("axes") as? JsonArray
                stylesByValue = axes.orEmpty().filterIsInstance<JsonObject>()
                    .flatMap { (it["values"] as? JsonArray).orEmpty() }
                    .filterIsInstance<JsonObject>()
                    .associate { it["id"] to it["styleId"] }
                null
            }
            "component_config_get" -> (result.json() as? JsonObject)
                ?.takeIf { it["appearanceId"] == appearance && matchesSelection(call.arguments) }
                ?.let { it["propertyValues"] as? JsonArray }?.let(::describe)
            else -> null
        }
    }

    private fun ToolResult.json() = runCatching { Json.parseToJsonElement(content) }.getOrNull()

    private fun matchesSelection(arguments: JsonObject): Boolean {
        val selected = arguments["selectedStyleIds"] as? JsonArray
        val ids = arguments["selectedValueIds"] as? JsonArray
        return selected?.toSet() == styles || ids?.map(stylesByValue::get)?.toSet() == styles
    }

    private fun describe(rows: JsonArray): String? {
        // Значения других состояний не должны вытеснять базовые токены.
        val values = rows.filterIsInstance<JsonObject>()
            .filter { (it["states"] as? JsonArray).isNullOrEmpty() }
            .groupBy { it["propertyName"] }
        fun token(name: String): String? {
            val row = values[JsonPrimitive(name)]?.singleOrNull() ?: return null
            return listOf("tokenName", "value").firstNotNullOfOrNull { key ->
                (row[key] as? JsonPrimitive)?.contentOrNull?.takeIf { TOKEN.matches(it) }
            }
        }
        val shape = token("shape") ?: return null
        val label = token("labelStyle") ?: return null
        return "Форма — `$shape`, типографика подписи — `$label`."
    }

    private companion object {
        val TOKEN = Regex("""[\p{L}\p{N}._-]+""")
    }
}
