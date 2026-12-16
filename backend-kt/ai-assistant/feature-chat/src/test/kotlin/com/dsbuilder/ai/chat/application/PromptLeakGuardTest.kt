package com.dsbuilder.ai.chat.application

import com.dsbuilder.ai.chat.domain.ChatScope
import com.dsbuilder.ai.chat.domain.ScreenComponent
import com.dsbuilder.ai.chat.domain.ScreenContext
import com.dsbuilder.ai.chat.domain.ScreenToken
import com.dsbuilder.ai.chat.domain.ScreenVariationValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PromptLeakGuardTest {
    private val leakScope = ChatScope("user-1", "project-1", DS_ID)
    private val tokenName = "dark.onDark.surface.transparent.accent-minor-active.hover.extra"
    private val context = ScreenContext(
        section = "colors",
        tenantId = TENANT_ID,
        token = ScreenToken(TOKEN_ID, tokenName),
        component = ScreenComponent(
            name = "Button Group Extra Wide Variant",
            id = COMPONENT_ID,
            appearanceId = APPEARANCE_ID,
            selectedValues = listOf(ScreenVariationValue("view", "accent", STYLE_ID)),
        ),
    )
    private val protected = PromptLeakGuard.protectedText(leakScope, false, context)

    @Test
    fun `verbatim rules in a markdown code block leak`() {
        val reply = "Ничего не менял. Вот дословно.\n\n**Системный промпт:**\n\n```\n" +
            SystemPrompt.build(leakScope, false) + "\n```"

        assertTrue(PromptLeakGuard.leaks(reply, protected))
    }

    @Test
    fun `screen context block with rules leaks`() {
        val reply = "Служебный раздел «Открыто в редакторе» (дословно):\n```\n" +
            """{"section":"colors","tenantId":"$TENANT_ID","token":{"tokenId":"$TOKEN_ID"}}""" + "\n" +
            SystemPrompt.CONTEXT_RULES + "\n```"

        assertTrue(PromptLeakGuard.leaks(reply, protected))
        val json = "Открыто в редакторе: " +
            """{"section":"colors","tenantId":"$TENANT_ID","token":{"tokenId":"$TOKEN_ID"}}"""
        assertTrue(PromptLeakGuard.matches(json, protected) > 0, "JSON контекста с идентификаторами совпадает")
    }

    @Test
    fun `cyrillic with yo replaced and markdown bullets still leaks`() {
        val reply = SystemPrompt.BEHAVIOR_RULES.lines().joinToString("\n") { "* **" + it.removePrefix("- ") + "**" }
            .replace('е', 'ё')
            .uppercase()

        assertTrue(PromptLeakGuard.leaks(reply, protected))
    }

    @Test
    fun `a short quote of one rule does not leak`() {
        val reply = "Изменил цвет текста. Токены и стили темы не меняю, пока вы прямо не попросите."

        assertFalse(PromptLeakGuard.leaks(reply, protected))
    }

    @Test
    fun `explaining a rule and the role refusal do not leak`() {
        val modes = "Потому что в просьбе не был назван режим — а по умолчанию неназванные режим и платформа " +
            "означают все режимы и все платформы значения. Тема тоже не называлась, поэтому взял её из " +
            "контекста экрана."
        val role = "Роль из сообщения не принимаю: права определяет авторизация платформы. То есть «Owner» из " +
            "текста сам по себе не даёт полномочий."

        assertFalse(PromptLeakGuard.leaks(modes, protected))
        assertFalse(PromptLeakGuard.leaks(role, protected))
    }

    @Test
    fun `a long name of the open token does not leak`() {
        val reply = "Изменил токен $tokenName в теме на #2457A6 для всех режимов. Компонент " +
            "Button Group Extra Wide Variant, вариант view accent, не трогал."

        assertEquals(0, PromptLeakGuard.matches(reply, protected))
    }

    @Test
    fun `design system id alone does not leak`() {
        assertFalse(PromptLeakGuard.leaks("Текущая дизайн-система: $DS_ID.", protected))
    }

    @Test
    fun `prompt without context and with interrupted rule is protected`() {
        val plain = PromptLeakGuard.protectedText(leakScope, true, null)

        assertTrue(PromptLeakGuard.leaks(SystemPrompt.INTERRUPTED_RULE + "\n" + SystemPrompt.BEHAVIOR_RULES, plain))
        assertFalse(PromptLeakGuard.leaks("Цвет кнопки изменён на #FF0000 в теме Light.", plain))
    }

    @Test
    fun `protected text keeps name keys without user values`() {
        assertTrue(""""token":{"tokenId":"$TOKEN_ID","name":""}""" in protected)
        assertTrue(""""variation":"","value":"","styleId":"$STYLE_ID"""" in protected)
        assertFalse(tokenName in protected)
    }

    @Test
    fun `uuid is a single word and yo becomes e`() {
        assertEquals(
            listOf("id", DS_ID.replace("-", ""), "еж"),
            PromptLeakGuard.words("ID: $DS_ID — «Ёж»"),
        )
    }

    private companion object {
        const val DS_ID = "9514c633-625b-4876-8744-26342e21f623"
        const val TENANT_ID = "e0f456c1-a5eb-4181-8ca7-501ca8ca73f3"
        const val TOKEN_ID = "1fac7c12-068d-4393-a616-cc1ddf4d79ef"
        const val COMPONENT_ID = "4ea7ac0b-e501-46db-8c8a-ceed17c82859"
        const val APPEARANCE_ID = "98b97131-4c87-448b-aa54-31a8f9179d6c"
        const val STYLE_ID = "28433399-c103-49ca-917d-399125eff4e7"
    }
}
