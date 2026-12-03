package com.dsbuilder.ds.themes.application

import com.dsbuilder.ds.themes.application.colortokens.FakeColorTokenRepository
import com.dsbuilder.ds.themes.application.palette.FakeTenantPaletteRepository
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TenantTokenValueChecksTest {
    private val tokens = FakeColorTokenRepository()
    private val checks = TenantTokenValueChecks(tokens, FakeTenantPaletteRepository(null))

    @Test
    fun `non color imports get canonical values even when no color token exists`() = runBlocking {
        val values = listOf(
            input("\"120px\""),
            input("""{"value":120,"unit":"dp"}""", ThemeTokenPlatform.ANDROID),
            input("""{"fontFamily":"Example","fontSize":16}""", ThemeTokenPlatform.IOS),
        )

        val stored = checks.storedForm(values)

        assertEquals(values.map { it.copy(value = JsonArray(listOf(it.value))) }, stored)
        assertEquals(stored, checks.storedForm(stored))
    }

    @Test
    fun `native color layers still use existing stored form`() = runBlocking {
        val color = tokens.define("textPrimary")
        val values = listOf(
            input("\"#FFCF70FF\"").copy(tokenId = color),
            input("""[{"kind":"color","background":"#FFCF70FF"}]""", ThemeTokenPlatform.IOS)
                .copy(tokenId = color),
        )

        val stored = checks.storedForm(values)

        assertEquals(values.map { it.copy(value = Json.parseToJsonElement("""["#FFCF70FF"]""")) }, stored)
        assertNull(checks.colorViolation(UUID.randomUUID(), values))
    }

    @Test
    fun `palette opacity validation still examines original input`() = runBlocking {
        val color = tokens.define("textPrimary")
        val tenant = UUID.randomUUID()
        val palette = UUID.randomUUID()
        listOf("0.5", "\"0.5\"", "true", "[2]", "[0.1,0.2]").forEach { source ->
            val value = input(source).copy(tokenId = color, paletteId = palette)
            assertNotNull(checks.colorViolation(tenant, listOf(value)), source)
        }
        listOf("null", "[]", "[0.5]", "[\"0.5\"]").forEach { source ->
            val value = input(source).copy(tokenId = color, paletteId = palette)
            assertNull(checks.colorViolation(tenant, listOf(value)), source)
        }
    }

    @Test
    fun `empty forms and layer arrays keep their contents`() = runBlocking {
        val values = listOf("null", "\"\"", "[]", """[{"color":"#fff","blur":2},{"color":"#000","blur":4}]""")
            .map { input(it) }
        assertEquals(values, checks.storedForm(values))
    }

    private fun input(source: String, platform: ThemeTokenPlatform = ThemeTokenPlatform.WEB) = TenantTokenValueInput(
        UUID.randomUUID(),
        platform,
        null,
        null,
        Json.parseToJsonElement(source),
        0,
    )
}
