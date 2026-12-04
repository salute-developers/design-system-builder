package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.presentation.ImportComponentConfigRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/** Ресурс и HTTP-импорт должны строить одинаковые прикладные конфигурации без потерь. */
class ComposeComponentSeedResourceTest {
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
        assertEquals(request.toCommand(UUID.randomUUID()).components, ComposeComponentSeedResource.entries)
        assertEquals(144, ComposeComponentSeedResource.entries.size)
        assertEquals(74, ComposeComponentSeedResource.entries.map { it.componentName }.distinct().size)
    }
}
