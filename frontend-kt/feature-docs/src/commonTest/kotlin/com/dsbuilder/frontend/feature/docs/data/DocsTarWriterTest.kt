package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import okio.Buffer
import okio.BufferedSink
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DocsTarWriterTest {
    private val longFile =
        "com_sdds_compose_uikit_fixtures_samples_navigationbar_NavigationBar_BottomTextAndContentMultiplyActions.png"

    @Test
    fun `long file name is written with pax path header`() {
        val fs = TarMemoryFileSystem()
        fs.put("/docs/assets/screenshots/$longFile", "png")
        fs.put("/docs/content/page.md", "# Page")

        val entries = readTar(write(fs))

        assertEquals(
            listOf("assets/", "assets/screenshots/", "assets/screenshots/$longFile", "content/", "content/page.md"),
            entries.map { it.path },
        )
        assertEquals("png", entries.single { it.path.endsWith(".png") }.content)
        assertEquals(1, entries.count { it.viaPax })
    }

    @Test
    fun `long path with long directories uses pax for unsplittable names only`() {
        val fs = TarMemoryFileSystem()
        val deep = "content/" + "d".repeat(90) + "/" + "e".repeat(60) + "/page.md"
        fs.put("/docs/$deep", "# Deep")

        val entry = readTar(write(fs)).single { it.path.endsWith("page.md") }

        assertEquals(deep, entry.path)
        assertEquals(false, entry.viaPax)
    }

    @Test
    fun `short paths are written without pax headers`() {
        val fs = TarMemoryFileSystem()
        fs.put("/docs/content/page.md", "# Page")
        fs.put("/docs/meta/components-info.json", "{}")

        val bytes = write(fs)
        val entries = readTar(bytes)

        assertTrue(entries.none { it.viaPax })
        assertTrue(rawTypeFlags(bytes).none { it == 'x' })
    }

    @Test
    fun `path over the service limit fails before writing the archive`() {
        val fs = TarMemoryFileSystem()
        val dir = "assets/screenshots/"
        fs.put("/docs/$dir" + "a".repeat(255 - dir.length - 4) + ".png", "ok")

        assertEquals(255, readTar(write(fs)).single { !it.isDirectory }.path.encodeToByteArray().size)

        fs.put("/docs/$dir" + "b".repeat(256 - dir.length - 4) + ".png", "too long")
        val error = assertFailsWith<IllegalArgumentException> { DocsTarWriter(fs).prepare("/docs", "/out/x.tar") }
        assertContains(error.message.orEmpty(), "256 bytes")
        assertContains(error.message.orEmpty(), "at most 255")
        assertContains(error.message.orEmpty(), "bbbb.png")
    }

    @Test
    fun `pax header name stays ascii for non ascii file names`() {
        val fs = TarMemoryFileSystem()
        val name = "content/" + "я".repeat(63) + ".png"
        fs.put("/docs/$name", "png")

        val bytes = write(fs)
        val paxHeaderName = bytes.copyOfRange(0, 100).let { field ->
            field.copyOfRange(0, field.indexOf(0).let { if (it < 0) 100 else it })
        }

        assertTrue(paxHeaderName.all { it in 0x20..0x7E }, paxHeaderName.decodeToString())
        assertEquals(name, readTar(bytes).single { !it.isDirectory }.path)
    }

    private fun write(fs: TarMemoryFileSystem): ByteArray {
        val buffer = Buffer()
        DocsTarWriter(fs).write("/docs", buffer, "/out/docs-bundle.tar")
        return buffer.readByteArray()
    }
}

private data class ParsedEntry(val path: String, val content: String, val isDirectory: Boolean, val viaPax: Boolean)

/** Минимальный читатель USTAR + PAX `path`, повторяющий правила `commons-compress` для этих полей. */
private fun readTar(bytes: ByteArray): List<ParsedEntry> {
    val result = mutableListOf<ParsedEntry>()
    var offset = 0
    var paxPath: String? = null
    while (offset + 512 <= bytes.size && !bytes.copyOfRange(offset, offset + 512).all { it == 0.toByte() }) {
        val header = bytes.copyOfRange(offset, offset + 512)
        val name = header.field(0, 100)
        val prefix = header.field(345, 155)
        val size = header.field(124, 12).trim().toLong(8).toInt()
        val type = header[156].toInt().toChar()
        verifyChecksum(header)
        val data = bytes.copyOfRange(offset + 512, offset + 512 + size)
        offset += 512 + ((size + 511) / 512) * 512
        if (type == 'x') {
            paxPath = parsePax(data)["path"]
        } else {
            val ustarPath = if (prefix.isEmpty()) name else "$prefix/$name"
            result += ParsedEntry(paxPath ?: ustarPath, data.decodeToString(), type == '5', paxPath != null)
            paxPath = null
        }
    }
    return result
}

private fun rawTypeFlags(bytes: ByteArray): List<Char> {
    val flags = mutableListOf<Char>()
    var offset = 0
    while (offset + 512 <= bytes.size) {
        val header = bytes.copyOfRange(offset, offset + 512)
        if (header.all { it == 0.toByte() }) break
        flags += header[156].toInt().toChar()
        val size = header.field(124, 12).trim().toLong(8).toInt()
        offset += 512 + ((size + 511) / 512) * 512
    }
    return flags
}

private fun parsePax(data: ByteArray): Map<String, String> {
    val records = mutableMapOf<String, String>()
    var position = 0
    while (position < data.size) {
        val space = data.indexOfFirst(position) { it == ' '.code.toByte() }
        val length = data.copyOfRange(position, space).decodeToString().toInt()
        val record = data.copyOfRange(space + 1, position + length - 1).decodeToString()
        assertEquals('\n'.code.toByte(), data[position + length - 1], "PAX record length must point at newline")
        records[record.substringBefore('=')] = record.substringAfter('=')
        position += length
    }
    return records
}

private fun ByteArray.indexOfFirst(from: Int, predicate: (Byte) -> Boolean): Int {
    for (i in from until size) if (predicate(this[i])) return i
    error("Separator not found")
}

private fun ByteArray.field(start: Int, length: Int): String {
    val slice = copyOfRange(start, start + length)
    val end = slice.indexOf(0).let { if (it < 0) length else it }
    return slice.copyOfRange(0, end).decodeToString()
}

private fun verifyChecksum(header: ByteArray) {
    val stored = header.field(148, 8).trim().toInt(8)
    val copy = header.copyOf()
    for (i in 148..155) copy[i] = ' '.code.toByte()
    assertEquals(stored, copy.sumOf { it.toInt() and 0xff })
}

private class TarMemoryFileSystem : WorkspaceFileSystem {
    private val directories = mutableSetOf<String>()
    private val files = mutableMapOf<String, ByteArray>()

    fun put(path: String, text: String) {
        createDirectories(requireNotNull(parent(path)))
        files[path] = text.encodeToByteArray()
    }

    override fun currentWorkingDirectory() = "/"

    override fun parent(path: String): String? = path.toPath().parent?.toString()

    override fun resolve(parent: String, child: String): String =
        parent.toPath().resolve(child, normalize = true).toString()

    override fun absolutePath(path: String): String = resolve("/", path)

    override fun exists(path: String) = path in directories || path in files

    override fun isDirectory(path: String) = path in directories

    override fun createDirectories(path: String) {
        directories += generateSequence(path, ::parent)
    }

    override fun listFiles(path: String): List<String> = (files.keys + directories).filter { parent(it) == path }

    override fun readText(path: String) = readBytes(path).decodeToString()

    override fun readBytes(path: String) = files.getValue(path)

    override fun writeText(path: String, text: String) = writeBytes(path, text.encodeToByteArray())

    override fun writeBytes(path: String, bytes: ByteArray) {
        files[path] = bytes
    }

    override fun sink(path: String): BufferedSink = error("Unused")

    override fun deleteFile(path: String) {
        files.remove(path)
    }
}
