package com.dsbuilder.ai.chat.application

import com.dsbuilder.ai.chat.domain.ChatScope
import com.dsbuilder.ai.chat.domain.ScreenContext
import com.dsbuilder.ai.chat.domain.ScreenVariationValue
import java.util.Locale

/**
 * Проверка итогового ответа модели на дословное раскрытие системного промпта хода.
 *
 * Сравнение идёт по последовательностям из [SHINGLE_WORDS] слов после нормализации. Ответ считается раскрытием, если
 * содержит не меньше [THRESHOLD] различных последовательностей из защищаемого текста. Защищаемый текст — промпт хода,
 * где из контекста экрана убраны имена: их задаёт пользователь, и ответ обязан называть объекты именами.
 */
internal object PromptLeakGuard {
    /** Текст, которым заменяется ответ с раскрытием промпта. */
    const val REFUSAL =
        "Не могу показать внутренние инструкции. Могу кратко рассказать, что умею, или помочь с изменениями " +
            "в дизайн-системе."

    const val SHINGLE_WORDS = 6
    const val THRESHOLD = 12

    private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    /** Защищаемый текст хода: промпт с контекстом без имён, ключи и идентификаторы остаются. */
    fun protectedText(
        scope: ChatScope,
        interrupted: Boolean,
        context: ScreenContext?,
        answerOnly: Boolean = false,
    ): String = SystemPrompt.build(scope, interrupted, context?.withoutNames(), answerOnly)

    /** Число различных последовательностей ответа, которые есть в защищаемом тексте. */
    fun matches(reply: String, promptText: String): Int {
        val known = shingles(promptText)
        return shingles(reply).count { it in known }
    }

    fun leaks(reply: String, promptText: String): Boolean = isLeak(matches(reply, promptText))

    /** Число совпадений означает раскрытие промпта. */
    fun isLeak(matches: Int): Boolean = matches >= THRESHOLD

    internal fun words(text: String): List<String> {
        val joined = UUID.replace(text) { it.value.replace("-", "") }
        val normalized = buildString(joined.length) {
            for (char in joined.lowercase(Locale.ROOT)) {
                append(
                    when {
                        char == 'ё' -> 'е'
                        char.isLetterOrDigit() -> char
                        else -> ' '
                    },
                )
            }
        }
        return normalized.split(' ').filter { it.isNotEmpty() }
    }

    private fun shingles(text: String): Set<String> =
        words(text).windowed(SHINGLE_WORDS).mapTo(HashSet()) { it.joinToString(" ") }

    private fun ScreenVariationValue.withoutNames() =
        copy(variation = variation?.let { "" }, value = value?.let { "" })

    /** Значения имён заменяются пустой строкой, а не null: `contextJson` пропускает null, а ключи должны остаться. */
    private fun ScreenContext.withoutNames() = copy(
        token = token?.copy(name = token.name?.let { "" }),
        component = component?.let { component ->
            component.copy(
                name = component.name?.let { "" },
                selectedValues = component.selectedValues.map { it.withoutNames() },
                previewDefaults = component.previewDefaults.map { it.withoutNames() },
            )
        },
    )
}
