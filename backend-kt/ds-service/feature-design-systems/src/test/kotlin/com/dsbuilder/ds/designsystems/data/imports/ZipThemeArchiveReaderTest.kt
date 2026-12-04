package com.dsbuilder.ds.designsystems.data.imports

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.designsystems.application.ParsedThemeArchive
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ZipThemeArchiveReaderTest {
    @Test
    fun `declared gradient retains solid web and native gradient`() = runBlocking<Unit> {
        val result = ZipThemeArchiveReader().read(archive())
        val theme = assertIs<DsResult.Success<*>>(result).value as ParsedThemeArchive
        assertEquals("gradient", theme.definitions.single().type)
        assertEquals(3, theme.values.size)
        assertEquals("dark", theme.values.first().mode)
        assertEquals("#FFFFFF", theme.values.first().value.jsonPrimitive.content)
    }

    @Test
    fun `conflicting declarations and duplicate JSON keys fail before writing`() = runBlocking<Unit> {
        for (meta in listOf(
            """{"name":"brand","tokens":[
              {"name":"dark.paint","type":"gradient"},{"name":"light.paint","type":"color"}]}""",
            """{"name":"one","name":"two","tokens":[]}""",
        )) assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(archive(mapOf("meta.json" to meta))))
    }

    @Test
    fun `unsafe paths missing files and oversized contents are rejected`() = runBlocking<Unit> {
        assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(archive(mapOf("../escape" to "bad"))))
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
        )) assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(archive(changes)))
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
    fun `archive entry limit returns size error at 257 entries`() = runBlocking<Unit> {
        val allowed = archive((0 until 251).associate { "extra-$it" to "" })
        assertIs<DsResult.Success<*>>(ZipThemeArchiveReader().read(allowed))
        val oversized = archive((0 until 252).associate { "extra-$it" to "" })
        val result = assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(oversized))
        assertEquals("THEME_ARCHIVE_TOO_LARGE", assertIs<DsFailure.InvalidRequest>(result.error).code)
    }

    @Test
    fun `names must be JSON strings and remain nonempty after mode removal`() = runBlocking<Unit> {
        for (name in listOf("null", "123", "false", "\" \"")) {
            val meta = """{"name":$name,"tokens":[{"name":"paint","type":"gradient"}]}"""
            val failure = assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(archive(mapOf("meta.json" to meta))))
            assertEquals("meta.json", assertIs<DsFailure.InvalidRequest>(failure.error).details["path"])
        }
        for (name in listOf("dark.", "light.", "dark. ")) {
            val meta = """{"name":"brand","tokens":[{"name":"$name","type":"gradient"}]}"""
            assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(archive(mapOf("meta.json" to meta))))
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
            listOf("web", "ios", "android").forEach { files["$it/${it}_$type.json"] = "{}" }
            files["web/web_$type.json"] = """{"x":[$element,$element]}"""
            val rejected = assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(archive(files)))
            assertEquals("web/web_$type.json", assertIs<DsFailure.InvalidRequest>(rejected.error).details["path"])
            files["web/web_$type.json"] = """{"x":[$element]}"""
            assertIs<DsResult.Success<*>>(ZipThemeArchiveReader().read(archive(files)))
        }
        assertIs<DsResult.Success<*>>(
            ZipThemeArchiveReader().read(
                archive(
                    mapOf(
                        "web/web_gradient.json" to """{"dark.paint":["#FFFFFF","#000000"]}""",
                    ),
                ),
            ),
        )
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
        assertIs<DsResult.Success<*>>(ZipThemeArchiveReader().read(archive(changes)))
    }

    @Test
    fun `invalid UTF8 is rejected with the source path`() = runBlocking<Unit> {
        val bad = """{"name":"brand","tokens":[]}""".toByteArray().also { it[9] = 0xff.toByte() }
        val failure = assertIs<DsResult.Failure>(ZipThemeArchiveReader().read(archive(raw = mapOf("meta.json" to bad))))
        assertEquals("meta.json", assertIs<DsFailure.InvalidRequest>(failure.error).details["path"])
    }

    private fun archive(
        changes: Map<String, String> = emptyMap(),
        raw: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val gradient = """{"dark.paint":[{
          "kind":"linear","colors":["#FFFFFF","#000000"],"locations":[0,1],"angle":90}]}"""
        val files = linkedMapOf(
            "meta.json" to """{"name":"brand","tokens":[{"name":"dark.paint","type":"gradient","enabled":false}]}""",
            "web/web_gradient.json" to """{"dark.paint":"#FFFFFF"}""",
            "android/android_gradient.json" to gradient,
            "ios/ios_gradient.json" to gradient,
            "reactNative/reactNative_gradient.json" to "ignored",
        ) + changes
        return ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                files.forEach { (name, value) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(raw[name] ?: value.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
    }
}
