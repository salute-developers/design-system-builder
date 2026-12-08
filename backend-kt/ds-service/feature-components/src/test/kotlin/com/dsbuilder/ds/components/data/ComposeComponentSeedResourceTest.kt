package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.presentation.ImportComponentConfigRequest
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Ресурс и HTTP-импорт должны строить одинаковые прикладные конфигурации без потерь. */
class ComposeComponentSeedResourceTest {
    @Test
    fun `Compose resource rejects a different Core platform before looking up releases`() {
        val resource = ComposeComponentSeedResource { """{"core":{"libraryId":"plasma-new-hope","platform":"web"}}""" }
        val error = assertFailsWith<DesignSystemInitializationException> { resource.contents }
        val failure = assertIs<DsFailure.Unprocessable>(error.failure)
        assertEquals("COMPOSE_SEED_INVALID", failure.code)
        assertTrue(failure.message.contains("ожидается платформа compose, указана web"))
    }

    @Test
    fun `seed payload is equivalent to standard HTTP import mapping`() {
        val raw = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/compose-component-seeds.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        val body = buildJsonObject {
            put("platform", "compose")
            put("meta", buildJsonObject { put("name", "sdds_serv") })
            put("components", raw.getValue("components"))
        }
        val request = Json.decodeFromJsonElement(ImportComponentConfigRequest.serializer(), body)
        val entries = ComposeComponentSeedResource().contents.entries
        assertEquals(request.toCommand(UUID.randomUUID()).components, entries)
        assertEquals(144, entries.size)
        assertEquals(74, entries.map { it.componentName }.distinct().size)
    }
}
