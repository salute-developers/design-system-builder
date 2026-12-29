package com.dsbuilder.ds.designsystems.data.imports

import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.designsystems.application.DesignSystemArchive
import com.dsbuilder.ds.designsystems.application.ExportedDefinition
import com.dsbuilder.ds.designsystems.application.ExportedTenant
import com.dsbuilder.ds.designsystems.application.ExportedValue
import com.dsbuilder.ds.designsystems.application.ParsedDesignSystemArchive
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ZipThemeArchiveWriterTest {
    private val color = definition("text.primary", "color")
    private val space = definition("space.m", "spacing")
    private val unused = definition("text.unused", "color")

    @Test
    fun `archive follows the theme fetch layout and reads back`() = runBlocking<Unit> {
        val written = ZipThemeArchiveWriter().write(archive())
        val files = unzip(written.bytes)
        assertEquals(
            setOf(
                "palette.json",
                "sdds_serv/meta.json",
                "sdds_serv/tenant.json",
                "sdds_serv/web/web_color.json",
                "sdds_serv/android/android_color.json",
                "sdds_serv/web/web_spacing.json",
            ),
            files.keys,
        )
        assertEquals(files.size, written.entries)
        // Форма `theme fetch`: ключи с префиксом режима, значения распакованы, токен без значений — без режима.
        val meta = Json.parseToJsonElement(files.getValue("sdds_serv/meta.json")).jsonObject
        assertEquals("SDDS Serv", meta.getValue("name").jsonPrimitive.content)
        assertEquals("latest", meta.getValue("version").jsonPrimitive.content)
        val names = meta.getValue("tokens").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
        assertEquals(listOf("dark.text.primary", "light.text.primary", "space.m", "text.unused"), names)
        val first = meta.getValue("tokens").jsonArray.first().jsonObject
        assertEquals(
            listOf("dark", "text", "primary"),
            first.getValue("tags").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals("text.primary", first.getValue("displayName").jsonPrimitive.content)
        val web = Json.parseToJsonElement(files.getValue("sdds_serv/web/web_color.json")).jsonObject
        assertEquals(listOf("dark.text.primary", "light.text.primary"), web.keys.toList())
        val details = Json.parseToJsonElement(files.getValue("sdds_serv/tenant.json")).jsonObject
        assertEquals(
            JsonArray(listOf(JsonPrimitive("[general.blue.500]"))),
            details.getValue("stored").jsonObject.getValue("web").jsonObject.getValue("dark.text.primary"),
        )
        assertEquals(
            listOf("dark.text.primary"),
            details.getValue("flags").jsonObject.getValue("android").jsonObject.getValue("overridden").jsonArray
                .map { it.jsonPrimitive.content },
        )
        val parsed = assertIs<DsResult.Success<ParsedDesignSystemArchive>>(ZipThemeArchiveReader().read(written.bytes))
        val tenant = parsed.value.tenants.single()
        assertEquals("SDDS Serv", tenant.name)
        assertTrue(tenant.values.single { it.platform == "android" }.overridden)
        assertEquals(
            setOf("text.primary", "space.m", "text.unused"),
            parsed.value.definitions().map { it.name }.toSet(),
        )
    }

    @Test
    fun `directory names follow the fetch rule with reserved names and collisions`() {
        val one = UUID.fromString("11111111-0000-0000-0000-000000000000")
        val two = UUID.fromString("22222222-0000-0000-0000-000000000000")
        val names = ZipThemeArchiveWriter.directories(
            listOf(
                tenant(one, "Тёмная"),
                tenant(two, ".."),
                tenant(UUID.randomUUID(), "A  b__c"),
                tenant(UUID.fromString("33333333-0000-0000-0000-000000000000"), "x y"),
                tenant(UUID.fromString("44444444-0000-0000-0000-000000000000"), "X_Y"),
            ),
        ).map { it.second }
        assertEquals(one.toString(), names[0])
        assertEquals(two.toString(), names[1])
        assertEquals("a_b_c", names[2])
        assertEquals(listOf("x_y_33333333", "x_y_44444444"), names.drop(3))
    }

    private fun archive() = DesignSystemArchive(
        UUID.randomUUID(),
        listOf(color, space, unused),
        listOf(
            tenant(UUID.randomUUID(), "SDDS Serv").copy(
                values = listOf(
                    value(
                        color,
                        "web",
                        "dark",
                        JsonPrimitive("#0000FF"),
                        JsonArray(listOf(JsonPrimitive("[general.blue.500]"))),
                    ),
                    value(color, "web", "light", JsonPrimitive("#FFFFFF")),
                    value(color, "android", "dark", JsonPrimitive("#000000")).copy(overridden = true),
                    value(space, "web", null, JsonPrimitive("8px")),
                ),
            ),
        ),
        JsonObject(mapOf("blue" to JsonObject(mapOf("500" to JsonPrimitive("#0000FF"))))),
    )

    private fun tenant(id: UUID, name: String) =
        ExportedTenant(id, name, null, JsonObject(emptyMap()), null, emptyList())

    private fun value(
        definition: ExportedDefinition,
        platform: String,
        mode: String?,
        file: kotlinx.serialization.json.JsonElement,
        stored: kotlinx.serialization.json.JsonElement? = null,
    ) = ExportedValue(definition.id, platform, mode, file, stored, overridden = false, detached = false)

    private fun definition(name: String, type: String) =
        ExportedDefinition(UUID.randomUUID(), name, type, null, null, true, Instant.EPOCH, Instant.EPOCH)

    private fun unzip(bytes: ByteArray): Map<String, String> = buildMap {
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                put(entry.name, zip.readBytes().decodeToString())
            }
        }
    }
}
