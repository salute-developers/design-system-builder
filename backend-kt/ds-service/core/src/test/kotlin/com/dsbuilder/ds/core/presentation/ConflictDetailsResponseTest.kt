package com.dsbuilder.ds.core.presentation

import com.dsbuilder.ds.core.application.DsFailure
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConflictDetailsResponseTest {
    @Test
    fun `string details are rendered next to numeric details`() {
        val response = DsFailure.Conflict(
            "TENANT_NAME_CONFLICT",
            details = mapOf("steps" to listOf(500)),
            textDetails = mapOf("names" to listOf("dark", "light")),
        ).toErrorResponse()

        val details = requireNotNull(response.details)
        assertEquals(JsonArray(listOf(JsonPrimitive(500))), details.getValue("steps").jsonArray)
        assertEquals(JsonArray(listOf(JsonPrimitive("dark"), JsonPrimitive("light"))), details.getValue("names"))
    }

    @Test
    fun `numeric details keep their previous shape`() {
        val response = DsFailure.Conflict("PALETTE_STEP_MISSING", details = mapOf("steps" to listOf(1, 2)))
            .toErrorResponse()

        assertEquals(setOf("steps"), requireNotNull(response.details).keys)
        assertNull(DsFailure.Conflict("SIMPLE").toErrorResponse().details)
    }
}
