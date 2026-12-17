package com.dsbuilder.ai.chat.application

import com.dsbuilder.ai.chat.domain.ChatEvent
import com.dsbuilder.ai.chat.domain.LlmResponse
import com.dsbuilder.ai.chat.domain.ScreenComponent
import com.dsbuilder.ai.chat.domain.ScreenContext
import com.dsbuilder.ai.chat.domain.ScreenVariationValue
import com.dsbuilder.ai.chat.domain.ToolCall
import com.dsbuilder.ai.chat.domain.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FocusedReadTurnTest {
    private val context = ScreenContext(
        "components",
        component = ScreenComponent(
            name = "Button",
            appearanceId = "button",
            selectedValues = listOf(ScreenVariationValue("size", "S", "small")),
            previewDefaults = listOf(ScreenVariationValue("view", "Default", "default")),
        ),
    )
    private val question = "Покажи токены формы и типографики этой кнопки"
    private val config = "component_config_get"
    private val axes = "component_variations_get"
    private val search = "documentation_search"
    private val unrelated = ToolCall("extra", "tokens_list", args())
    private val small = selection("s", "small")
    private val medium = selection("m", "medium")

    private fun selection(id: String, size: String) = ToolCall(
        id,
        config,
        Json.parseToJsonElement(
            """{"appearanceId":"button","selectedStyleIds":["default","$size"],
                "propertyNames":["shape","labelStyle"]}""",
        ).jsonObject,
    )

    private fun docs(id: String, platform: String) =
        ToolCall(id, search, args("platform" to platform, "query" to "setup"))

    private fun tools() = FakeToolbox(
        allowed = setOf(config, axes, search, unrelated.name),
        results = mapOf(
            config to { call ->
                val rows = listOfNotNull(
                    """{"propertyName":"shape","tokenName":"round.${call.id}","states":[]}""",
                    if (call.id == "partial") {
                        null
                    } else {
                        """{"propertyName":"labelStyle","tokenName":null,"value":"body.${call.id}.bold","states":[]}"""
                    },
                )
                ToolResult(
                    call.id, config,
                    """{"appearanceId":${call.arguments["appearanceId"]},"propertyValues":[${rows.joinToString()}]}""",
                    false,
                )
            },
            axes to {
                val sizes = """[{"id":"s","styleId":"small"},{"id":"m","styleId":"medium"}]"""
                val view = """[{"id":"d","styleId":"default"}]"""
                ToolResult(it.id, axes, """[{"values":$sizes},{"values":$view}]""", false)
            },
            search to { ToolResult(it.id, search, "{}", true, "NOT_FOUND") },
        ),
    )

    @Test
    fun selectedTokensFinishEvenOnLastStepAndSkipOtherCallsInTheBatch() = runBlocking {
        val llm = ScriptedLlm({ LlmResponse.ToolCalls(listOf(small, medium, unrelated)) })
        val harness = TurnHarness(llm, tools(), limits(maxSteps = 1))
        val events = harness.run(listOf(user(question)), context = context)
        assertEquals(listOf("s"), harness.toolbox.executed.map { it.id })
        val reply = events.filterIsInstance<ChatEvent.Message>().single().text
        assertTrue("round.s" in reply && "body.s.bold" in reply)
        assertEquals(reply, events.finalState().last().text)
        assertEquals(listOf("s"), events.finalState().flatMap { it.toolCalls }.map { it.id })
        assertEquals(listOf("s"), events.finalState().mapNotNull { it.toolResult?.callId })
        assertTrue(events.none { it is ChatEvent.Error })
    }

    @Test
    fun explicitlyNamedButtonDoesNotCompleteFromTheOpenBody() = runBlocking {
        val body = context.copy(component = context.component?.copy(name = "Body", appearanceId = "body"))
        val bodyRead = ToolCall(
            "body",
            config,
            Json.parseToJsonElement("""{"appearanceId":"body","selectedStyleIds":["default","small"]}""").jsonObject,
        )
        val llm = ScriptedLlm(
            { LlmResponse.ToolCalls(listOf(bodyRead)) },
            { LlmResponse.ToolCalls(listOf(small)) },
        )
        val harness = TurnHarness(llm, tools())
        harness.run(listOf(user(question)), context = body)
        assertEquals(listOf("body", "s"), harness.toolbox.executed.map { it.id })
    }

    @Test
    fun otherSizesAndIncompleteResultsCannotEndASelectedRead() = runBlocking {
        val llm = ScriptedLlm(
            { LlmResponse.ToolCalls(listOf(medium, small.copy(id = "partial"))) },
            { LlmResponse.ToolCalls(listOf(small)) },
            { LlmResponse.ToolCalls(listOf(unrelated)) },
        )
        val harness = TurnHarness(llm, tools())
        val events = harness.run(listOf(user(question)), context = context)
        assertEquals(listOf("m", "partial", "s"), harness.toolbox.executed.map { it.id })
        assertTrue("body.s.bold" in events.filterIsInstance<ChatEvent.Message>().single().text)
    }

    @Test
    fun selectedValuesCanBeMatchedUsingTheAxesReadInThisTurn() = runBlocking {
        val variations = ToolCall("axes", axes, args("appearanceId" to "button"))
        fun configByValue(id: String) = ToolCall(
            id,
            config,
            Json.parseToJsonElement("""{"appearanceId":"button","selectedValueIds":["$id","d"]}""").jsonObject,
        )
        val llm = ScriptedLlm(
            { LlmResponse.ToolCalls(listOf(variations)) },
            { LlmResponse.ToolCalls(listOf(configByValue("m"), configByValue("s"), unrelated)) },
        )
        val harness = TurnHarness(llm, tools())
        val events = harness.run(listOf(user("Какие у неё токены формы и типографики?")), context = context)
        assertEquals(listOf("axes", "m", "s"), harness.toolbox.executed.map { it.id })
        assertTrue("body.s.bold" in events.filterIsInstance<ChatEvent.Message>().single().text)
    }

    @Test
    fun successfulSearchAndMissingOtherPlatformDoNotStopTheRequestedRead() = runBlocking {
        val fetch = ToolCall("source", "documentation_fetch", args("kbUrl" to "guide"))
        val toolbox = FakeToolbox(
            allowed = setOf(search, fetch.name),
            results = mapOf(
                search to {
                    if (it.id == "wrong") {
                        ToolResult(it.id, search, "{}", true, "NOT_FOUND")
                    } else {
                        ToolResult(it.id, search, """{"kbUrl":"guide"}""", false)
                    }
                },
            ),
        )
        val llm = ScriptedLlm(
            { LlmResponse.ToolCalls(listOf(docs("wrong", "react"), docs("ios", "ios"))) },
            { LlmResponse.ToolCalls(listOf(fetch)) },
            { LlmResponse.Text("Пример из документации") },
        )
        val events = TurnHarness(llm, toolbox).run(listOf(user("Как интегрировать ДС в iOS?")))
        assertEquals(listOf("wrong", "ios", "source"), toolbox.executed.map { it.id })
        assertEquals("Пример из документации", events.finalState().last().text)
    }

    @Test
    fun comparisonAndAdditionalPropertiesStillReachTheModel() = runBlocking {
        for (request in listOf(
            "$question для S и M",
            "$question и отступы",
            "$question в Swift и React",
            "$question и измени цвет",
            "$question в JSON",
        )) {
            val llm = ScriptedLlm(
                { LlmResponse.ToolCalls(listOf(small, medium)) },
                { LlmResponse.Text("сравнение") },
            )
            val harness = TurnHarness(llm, tools())
            val events = harness.run(listOf(user(request)), context = context)
            assertEquals(2, harness.toolbox.executed.size)
            assertEquals("сравнение", events.finalState().last().text)
        }
    }

    @Test
    fun missingRequestedPublicationStopsBeforeOtherPlatformsOrTokens() = runBlocking {
        val llm = ScriptedLlm(
            { LlmResponse.ToolCalls(listOf(docs("ios", "SwiftUI"), docs("other", "compose"), unrelated)) },
            { LlmResponse.ToolCalls(listOf(docs("web", "react"))) },
        )
        val harness = TurnHarness(llm, tools())
        val events = harness.run(listOf(user("Как интегрировать эту дизайн-систему в iOS-приложение?")))
        assertEquals(listOf("ios"), harness.toolbox.executed.map { it.id })
        assertEquals(1, llm.requests.size)
        val reply = events.filterIsInstance<ChatEvent.Message>().single().text
        assertTrue("iOS" in reply && "пример" in reply)
        assertEquals(reply, events.finalState().last().text)
        assertTrue(events.none { it is ChatEvent.Error })
    }

    @Test
    fun explicitlyRequestedSecondPlatformCanBeSearchedInAnotherStep() = runBlocking {
        val llm = ScriptedLlm(
            { LlmResponse.ToolCalls(listOf(docs("ios", "ios"))) },
            { LlmResponse.ToolCalls(listOf(docs("web", "react"))) },
            { LlmResponse.Text("Нет примеров для iOS и React") },
        )
        val harness = TurnHarness(llm, tools())
        val events = harness.run(listOf(user("Как интегрировать ДС в iOS и React?")))
        assertEquals(listOf("ios", "web"), harness.toolbox.executed.map { it.id })
        assertEquals("Нет примеров для iOS и React", events.finalState().last().text)
    }
}
