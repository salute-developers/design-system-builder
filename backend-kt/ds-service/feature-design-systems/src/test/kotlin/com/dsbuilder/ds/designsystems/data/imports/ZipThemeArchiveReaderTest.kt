@file:Suppress("ktlint:standard:max-line-length")

package com.dsbuilder.ds.designsystems.data.imports

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.designsystems.application.ParsedDesignSystemArchive
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZipThemeArchiveReaderTest {
    @Test
    fun `declared gradient retains solid web and native gradient`() = runBlocking<Unit> {
        val theme = parsed(archive()).tenants.single()
        assertEquals("brand", theme.name)
        assertEquals("brand", theme.directory)
        assertEquals("gradient", theme.definitions.single().type)
        assertEquals(3, theme.values.size)
        assertEquals("dark", theme.values.first().mode)
        assertEquals("brand/web/web_gradient.json", theme.values.first().path)
        assertEquals("#FFFFFF", theme.values.single { it.platform == "web" }.value.jsonPrimitive.content)
    }

    @Test
    fun `two tenants are sorted by name and merge declarations from the first tenant`() = runBlocking<Unit> {
        val files = tenant("b_dir", "Light", """[{"name":"x","type":"color","description":"second"}]""") +
            tenant("a_dir", "dark", """[{"name":"dark.x","type":"color","description":"first"}]""") +
            mapOf("palette.json" to """{"blue":{"500":"#0000FF"}}""")
        val archive = parsed(zip(files))
        assertEquals(listOf("dark", "Light"), archive.tenants.map { it.name })
        assertEquals("first", archive.definitions().single().description)
        assertEquals("second", archive.definitions(listOf(archive.tenants[1])).single().description)
    }

    @Test
    fun `fetch output without tenant json is accepted with fetch token fields`() = runBlocking<Unit> {
        val meta = """{"name":"sdds_serv","version":"latest","tokens":[{"id":"a","designSystemId":"b",
            "name":"dark.text.primary","type":"color","displayName":"text.primary",
            "description":"Основной цвет. Градиент нормализован для iOS и Android","enabled":true,
            "tags":["dark","text","primary"],"createdAt":"x","updatedAt":"y"}]}"""
        val files = mapOf(
            "sdds_serv/meta.json" to meta,
            "sdds_serv/web/web_color.json" to """{"dark.text.primary":"#FFFFFF"}""",
            "palette.json" to "{}",
        )
        val theme = parsed(zip(files)).tenants.single()
        assertEquals("Основной цвет", theme.definitions.single().description)
        assertNull(theme.palette)
        assertNull(theme.colorConfiguration)
        assertFalse(theme.values.single().overridden)
    }

    @Test
    fun `service entries and empty directories of removed tenants are ignored`() = runBlocking<Unit> {
        val files = baseFiles() + mapOf(
            "__MACOSX/brand/._meta.json" to "junk",
            "brand/.DS_Store" to "junk",
            ".DS_Store" to "junk",
            "brand/web/._web_gradient.json" to "junk",
        )
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                listOf("old/", "old/web/").forEach {
                    zip.putNextEntry(ZipEntry(it))
                    zip.closeEntry()
                }
                files.forEach { (name, value) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(value.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        assertEquals(listOf("brand"), parsed(bytes).tenants.map { it.name })
    }

    @Test
    fun `layout errors are reported with the folder or file`() = runBlocking<Unit> {
        val cases = listOf(
            baseFiles() + mapOf("readme.txt" to "x") to "readme.txt",
            baseFiles() + mapOf("brand/notes.txt" to "x") to "brand/notes.txt",
            baseFiles() + mapOf("orphan/web/web_color.json" to "{}") to "orphan",
            mapOf("meta.json" to META, "web/web_gradient.json" to "{}") to "meta.json",
            mapOf("palette.json" to "{}") to "Архив не содержит",
        )
        cases.forEach { (files, expected) ->
            val failure = invalid(zip(files))
            assertTrue(failure.message.orEmpty().contains(expected), failure.message)
            assertEquals("THEME_ARCHIVE_INVALID", failure.code)
        }
        val packed = invalid(zip(baseFiles().mapKeys { (path, _) -> "tenants/$path" }))
        assertTrue(packed.message.orEmpty().contains("упакуйте его содержимое"), packed.message)
    }

    @Test
    fun `tenant names must be nonempty unique and within the length limit`() = runBlocking<Unit> {
        listOf("\" \"", "null", "\"${"a".repeat(256)}\"").forEach { name ->
            val failure = invalid(zip(mapOf("brand/meta.json" to """{"name":$name,"tokens":[]}""")))
            assertEquals("brand/meta.json", failure.details["path"])
        }
        val duplicate = tenant("one", "Brand", "[]") + tenant("two", " brand ", "[]")
        assertTrue(invalid(zip(duplicate)).message.orEmpty().contains("Повторяется имя темы"))
        assertEquals("a b", parsed(zip(tenant("one", "  a   b ", "[]"))).tenants.single().name)
    }

    @Test
    fun `same token with different types in two folders is rejected`() = runBlocking<Unit> {
        val files = tenant("one", "one", """[{"name":"x","type":"color"}]""") +
            tenant("two", "two", """[{"name":"X","type":"shadow"}]""")
        val failure = invalid(zip(files))
        assertTrue(failure.message.orEmpty().contains("one (color)"), failure.message)
    }

    @Test
    fun `tenant json carries description configuration palette flags and stored values`() = runBlocking<Unit> {
        val details = """{"description":" Тёмная ","colorConfiguration":{"profile":"sber"},
            "palette":{"template":[]},
            "flags":{"android":{"overridden":["dark.paint"]},"ios":{"detached":["dark.paint"]}},
            "stored":{"web":{"dark.paint":["[general.blue.500]"]}}}"""
        val theme = parsed(archive(mapOf("tenant.json" to details))).tenants.single()
        assertEquals("Тёмная", theme.description)
        assertEquals(JsonPrimitive("sber"), theme.colorConfiguration?.get("profile"))
        assertEquals(JsonArray(emptyList()), theme.palette?.get("template"))
        assertTrue(theme.values.single { it.platform == "android" }.overridden)
        assertTrue(theme.values.single { it.platform == "ios" }.detached)
        val web = theme.values.single { it.platform == "web" }
        assertEquals("[general.blue.500]", web.stored!!.jsonArray.single().jsonPrimitive.content)
        assertEquals("brand/tenant.json", theme.tenantFile)
    }

    @Test
    fun `tenant json errors point to tenant json`() = runBlocking<Unit> {
        listOf(
            """{"unknown":1}""",
            """{"description":1}""",
            """{"colorConfiguration":[]}""",
            """{"flags":{"web":{"overridden":["dark.missing"]}}}""",
            """{"flags":{"web":{"pinned":["dark.paint"]}}}""",
            """{"flags":{"rn":{}}}""",
            """{"stored":{"web":{"dark.missing":["#FFFFFF"]}}}""",
            """{"stored":{"web":{"dark.paint":null}}}""",
            """{"stored":{"ios":{"dark.paint":[123]}}}""",
            """{"description":"${"a".repeat(1001)}"}""",
        ).forEach { details ->
            val failure = invalid(archive(mapOf("tenant.json" to details)))
            assertEquals("brand/tenant.json", failure.details["path"], "$details → ${failure.message}")
        }
    }

    @Test
    fun `missing value files mean no values and null keys are skipped`() = runBlocking<Unit> {
        val files = mapOf(
            "brand/meta.json" to """{"name":"brand","tokens":[{"name":"dark.paint","type":"gradient"},
                {"name":"x","type":"color"}]}""",
            "brand/web/web_gradient.json" to """{"dark.paint":null}""",
        )
        val theme = parsed(zip(files)).tenants.single()
        assertTrue(theme.values.isEmpty())
        assertEquals(2, theme.definitions.size)
    }

    @Test
    fun `empty values are kept for the model to decide`() = runBlocking<Unit> {
        val theme = parsed(archive(mapOf("web/web_gradient.json" to """{"dark.paint":[]}"""))).tenants.single()
        assertEquals(JsonArray(emptyList()), theme.values.single { it.platform == "web" }.value)
    }

    @Test
    fun `conflicting declarations and duplicate JSON keys fail before writing`() = runBlocking<Unit> {
        for (meta in listOf(
            """{"name":"brand","tokens":[
              {"name":"dark.paint","type":"gradient"},{"name":"light.paint","type":"color"}]}""",
            """{"name":"one","name":"two","tokens":[]}""",
        )) invalid(archive(mapOf("meta.json" to meta)))
    }

    @Test
    fun `unsafe paths missing files and oversized contents are rejected`() = runBlocking<Unit> {
        assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(zip(mapOf("../escape" to "bad"))))
        assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(byteArrayOf(1, 2, 3)))
        val oversized = archive(mapOf("large" to "a".repeat(8 * 1024 * 1024 + 1)))
        val result = assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(oversized))
        assertEquals("THEME_ARCHIVE_TOO_LARGE", assertIs<DsFailure.InvalidRequest>(result.error).code)
    }

    @Test
    fun `undeclared values and invalid native containers are rejected`() = runBlocking<Unit> {
        for (changes in listOf(
            mapOf("web/web_gradient.json" to """{"dark.unknown":"#FFF"}"""),
            mapOf("ios/ios_gradient.json" to """{"dark.paint":123}"""),
            mapOf("web/web_unknown.json" to "{}"),
        )) invalid(archive(changes))
    }

    @Test
    fun `corrupted central directory and truncated end record are rejected`() = runBlocking<Unit> {
        val valid = archive()
        val index = (0..valid.size - 4).first { offset ->
            valid[offset] == 0x50.toByte() && valid[offset + 1] == 0x4b.toByte() &&
                valid[offset + 2] == 1.toByte() && valid[offset + 3] == 2.toByte()
        }
        val corrupted = valid.copyOf().also { it[index] = 0 }
        assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(corrupted))
        assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(valid.copyOf(valid.size - 10)))
    }

    @Test
    fun `archive entry limit returns size error after 1024 entries`() = runBlocking<Unit> {
        val base = baseFiles().size
        val allowed = zip(baseFiles() + (0 until 1024 - base).associate { "brand/._extra-$it" to "" })
        assertIs<DsResult.Success<*>>(ZipThemeArchiveReader().read(allowed))
        val oversized = zip(baseFiles() + (0 until 1025 - base).associate { "brand/._extra-$it" to "" })
        val result = assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(oversized))
        assertEquals("THEME_ARCHIVE_TOO_LARGE", assertIs<DsFailure.InvalidRequest>(result.error).code)
    }

    @Test
    fun `token declarations follow the token API rules and keys differ beyond case`() = runBlocking<Unit> {
        listOf(
            """{"name":"brand","tokens":[{"name":"dark.dark.paint","type":"gradient"}]}""",
            """{"name":"brand","tokens":[{"name":" dark.paint","type":"gradient"}]}""",
            """{"name":"brand","tokens":[{"name":"dark.paint","type":"gradient","description":"${"a".repeat(
                1001,
            )}"}]}""",
        ).forEach { meta -> invalid(archive(mapOf("meta.json" to meta))) }
        val meta = """{"name":"brand","tokens":[{"name":"dark.paint","type":"gradient"},{"name":"dark.Paint","type":"gradient"}]}"""
        invalid(
            archive(
                mapOf(
                    "meta.json" to meta,
                    "web/web_gradient.json" to """{"dark.paint":"#FFFFFF","dark.Paint":"#000000"}""",
                ),
            ),
        )
    }

    @Test
    fun `token names remain nonempty after mode removal`() = runBlocking<Unit> {
        for (name in listOf("dark.", "light.", "dark. ")) {
            val meta = """{"name":"brand","tokens":[{"name":"$name","type":"gradient"}]}"""
            invalid(archive(mapOf("meta.json" to meta)))
        }
    }

    @Test
    fun `single value types reject extra elements while layered types keep layers`() = runBlocking<Unit> {
        for (type in listOf("color", "spacing", "shape", "typography", "fontFamily")) {
            val element = if (type in listOf("typography", "fontFamily")) "{}" else "\"4px\""
            val files = mutableMapOf(
                "meta.json" to """{"name":"brand","tokens":[{"name":"x","type":"$type"}]}""",
                "web/web_gradient.json" to "{}",
                "ios/ios_gradient.json" to "{}",
                "android/android_gradient.json" to "{}",
            )
            files["web/web_$type.json"] = """{"x":[$element,$element]}"""
            val rejected = invalid(archive(files))
            assertEquals("brand/web/web_$type.json", rejected.details["path"])
            files["web/web_$type.json"] = """{"x":[$element]}"""
            assertIs<DsResult.Success<*>>(ZipThemeArchiveReader().read(archive(files)))
        }
        parsed(archive(mapOf("web/web_gradient.json" to """{"dark.paint":["#FFFFFF","#000000"]}""")))
    }

    @Test
    fun `shadow layers and singleton native sizes remain supported`() = runBlocking<Unit> {
        val changes = mutableMapOf(
            "meta.json" to """{"name":"brand","tokens":[
                {"name":"dark.paint","type":"gradient"},{"name":"x","type":"shadow"},
                {"name":"size","type":"spacing"}]}""",
            "web/web_shadow.json" to """{"x":["0px 1px 2px #000000","0px 2px 3px #FFFFFF"]}""",
            "web/web_spacing.json" to """{"size":["4px"]}""",
        )
        listOf("ios", "android").forEach {
            changes["$it/${it}_shadow.json"] = """{"x":[{"color":"#000000"},{"color":"#FFFFFF"}]}"""
            changes["$it/${it}_spacing.json"] = """{"size":[{"value":4}]}"""
        }
        parsed(archive(changes))
    }

    @Test
    fun `web rgb colors become HEX while other values stay as written`() = runBlocking<Unit> {
        val web = """{"dark.paint":[
          "linear-gradient(111deg, rgb(255, 255, 255) 13.93%, rgba(243,27,49,0.999) 269.94%)",
          "rgb(0, 125, 128)", "rgba(255, 0, 16, 0.5)", "rgb(256, 0, 0)", "rgb(0 125 128)", "rgba(0, 0, 0, 1)"]}"""
        val theme = parsed(archive(mapOf("web/web_gradient.json" to web))).tenants.single()
        assertEquals(
            listOf(
                "linear-gradient(111deg, #FFFFFF 13.93%, #F31B31 269.94%)",
                "#007D80",
                "#FF001080",
                "rgb(256, 0, 0)",
                "rgb(0 125 128)",
                "#000000",
            ),
            theme.values.first { it.platform == "web" }.value.jsonArray.map { it.jsonPrimitive.content },
        )
        val native = theme.values.first { it.platform == "ios" }.value.jsonArray.single().jsonObject
        assertEquals("#FFFFFF", native["colors"]!!.jsonArray.first().jsonPrimitive.content)
    }

    @Test
    fun `stored values keep rgb as written`() = runBlocking<Unit> {
        val details = """{"stored":{"web":{"dark.paint":["rgba(0, 125, 128, 0.2)"]}}}"""
        val web = parsed(
            archive(mapOf("tenant.json" to details)),
        ).tenants.single().values.single { it.platform == "web" }
        assertEquals("rgba(0, 125, 128, 0.2)", web.stored!!.jsonArray.single().jsonPrimitive.content)
    }

    @Test
    fun `invalid UTF8 is rejected with the source path`() = runBlocking<Unit> {
        val bad = """{"name":"brand","tokens":[]}""".toByteArray().also { it[9] = 0xff.toByte() }
        val failure = invalid(archive(raw = mapOf("brand/meta.json" to bad)))
        assertEquals("brand/meta.json", failure.details["path"])
    }

    private suspend fun parsed(bytes: ByteArray): ParsedDesignSystemArchive =
        assertIs<DsResult.Success<ParsedDesignSystemArchive>>(ZipThemeArchiveReader().read(bytes)).value

    private suspend fun invalid(bytes: ByteArray): DsFailure.InvalidRequest =
        assertIs<DsFailure.InvalidRequest>(assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(bytes)).error)

    private fun tenant(directory: String, name: String, tokens: String) =
        mapOf("$directory/meta.json" to """{"name":"$name","version":"latest","tokens":$tokens}""")

    private fun baseFiles(changes: Map<String, String> = emptyMap()): Map<String, String> {
        val gradient = """{"dark.paint":[{
          "kind":"linear","colors":["#FFFFFF","#000000"],"locations":[0,1],"angle":90}]}"""
        return (
            linkedMapOf(
                "meta.json" to META,
                "web/web_gradient.json" to """{"dark.paint":"#FFFFFF"}""",
                "android/android_gradient.json" to gradient,
                "ios/ios_gradient.json" to gradient,
                "reactNative/reactNative_gradient.json" to "ignored",
            ) + changes
            ).mapKeys { (path, _) -> "brand/$path" }
    }

    private fun archive(
        changes: Map<String, String> = emptyMap(),
        raw: Map<String, ByteArray> = emptyMap(),
    ): ByteArray = zip(baseFiles(changes), raw)

    private fun zip(files: Map<String, String>, raw: Map<String, ByteArray> = emptyMap()): ByteArray =
        ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                files.forEach { (name, value) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(raw[name] ?: value.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()

    private companion object {
        const val META = """{"name":"brand","tokens":[{"name":"dark.paint","type":"gradient","enabled":false}]}"""
    }
}
