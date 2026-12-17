package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import okio.BufferedSink

/** Записывает общий формат ustar независимо от платформенного сжатия. */
internal class DocsTarWriter(private val fileSystem: WorkspaceFileSystem) {
    fun write(sourceDir: String, sink: BufferedSink, excludedPath: String) {
        prepare(sourceDir, excludedPath)(sink)
    }

    /** Проверяет исходники до открытия выходного архива. */
    fun prepare(sourceDir: String, excludedPath: String): (BufferedSink) -> Unit {
        val root = fileSystem.absolutePath(sourceDir.trimEnd('/', '\\'))
        require(fileSystem.isDirectory(root)) { "Source dir is not a directory: $root" }
        val entries = collectEntries(root, fileSystem.absolutePath(excludedPath))
        return { sink -> writeTar(sink, root, entries) }
    }

    private fun collectEntries(root: String, excludedPath: String): List<TarEntry> {
        val result = mutableListOf<TarEntry>()
        walk(root, root, result, excludedPath)
        return result
    }

    private fun walk(root: String, current: String, out: MutableList<TarEntry>, excludedPath: String) {
        val children = fileSystem.listFiles(current).sorted()
        for (child in children) {
            val relPath = relativePath(root, child)
            if (relPath in EXCLUDED_FROM_ARCHIVE || fileSystem.absolutePath(child) == excludedPath) continue

            if (fileSystem.isDirectory(child)) {
                requireServerPathLimit("$relPath/")
                out.add(TarEntry(name = "$relPath/", size = 0, isDir = true))
                walk(root, child, out, excludedPath)
            } else {
                requireServerPathLimit(relPath)
                out.add(TarEntry(name = relPath, size = fileSystem.readBytes(child).size.toLong(), isDir = false))
            }
        }
    }

    /**
     * Сервис документации отклоняет архив с путём длиннее `ArchiveLimits.maxPathBytes` (255 байт UTF-8)
     * кодом `UNSAFE_ARCHIVE_PATH`. Проверяем это до открытия выходного архива, чтобы ошибка называла путь.
     */
    private fun requireServerPathLimit(path: String) {
        val bytes = path.encodeToByteArray().size
        require(bytes <= MAX_PATH_BYTES) {
            "Archive path is too long: $bytes bytes in UTF-8, the documentation service accepts at most " +
                "$MAX_PATH_BYTES: $path"
        }
    }

    private fun writeTar(sink: okio.BufferedSink, root: String, entries: List<TarEntry>) {
        for (entry in entries) {
            writeEntryHeaders(sink, entry.name, entry.size, entry.isDir)
            if (!entry.isDir) {
                sink.write(fileSystem.readBytes(joinPath(root, entry.name)))
                writePadding(sink, entry.size)
            }
        }
        sink.write(ByteArray(TAR_BLOCK * 2))
    }

    /**
     * Путь, который помещается в поля USTAR, пишется как раньше. Более длинный путь передаётся
     * расширенным заголовком PAX (`typeflag 'x'`, запись `path`), а в USTAR-заголовке остаётся
     * усечённое имя для читателей без поддержки PAX.
     */
    private fun writeEntryHeaders(sink: okio.BufferedSink, name: String, size: Long, isDir: Boolean) {
        require(name.isNotEmpty()) { "Tar entry name must not be empty" }
        require(size < (1L shl 33)) { "File too large for ustar size field: $size bytes" }
        val nameBytes = name.encodeToByteArray()
        val ustar = ustarName(nameBytes)
        if (ustar != null) {
            writeHeader(sink, ustar.first, ustar.second, size, if (isDir) DIRECTORY else REGULAR)
            return
        }
        val record = paxRecord("path", name)
        writeHeader(sink, ByteArray(0), paxHeaderName(nameBytes), record.size.toLong(), PAX_HEADER)
        sink.write(record)
        writePadding(sink, record.size.toLong())
        writeHeader(sink, ByteArray(0), fallbackName(nameBytes, isDir), size, if (isDir) DIRECTORY else REGULAR)
    }

    private fun writeHeader(
        sink: okio.BufferedSink,
        prefixBytes: ByteArray,
        nameBytes: ByteArray,
        size: Long,
        type: Char,
    ) {
        check(nameBytes.size <= NAME_FIELD) { "Tar name field overflow" }
        check(prefixBytes.size <= PREFIX_FIELD) { "Tar prefix field overflow" }
        val isDir = type == DIRECTORY
        val header = ByteArray(TAR_BLOCK)
        nameBytes.copyInto(header, 0, 0, nameBytes.size)
        writeOctal(header, 100, 8, if (isDir) "0000755" else "0000644")
        writeOctal(header, 108, 8, "0000000")
        writeOctal(header, 116, 8, "0000000")
        writeOctal(header, 124, 12, size.toString(8))
        writeOctal(header, 136, 12, "00000000000")
        for (i in 148..155) header[i] = ' '.code.toByte()
        header[156] = type.code.toByte()
        "ustar\u0000".encodeToByteArray().copyInto(header, 257)
        header[263] = '0'.code.toByte()
        header[264] = '0'.code.toByte()
        prefixBytes.copyInto(header, 345, 0, prefixBytes.size)
        var sum = 0
        for (byte in header) sum += byte.toInt() and 0xff
        writeOctal(header, 148, 7, sum.toString(8))
        header[155] = 0
        sink.write(header)
    }

    /** Разбивает путь на `prefix` и `name` USTAR или возвращает `null`, если путь не помещается. */
    private fun ustarName(nameBytes: ByteArray): Pair<ByteArray, ByteArray>? {
        if (nameBytes.size <= NAME_FIELD) return ByteArray(0) to nameBytes
        val minCut = (nameBytes.size - NAME_FIELD - 1).coerceAtLeast(1)
        val maxCut = minOf(PREFIX_FIELD, nameBytes.size - 1)
        for (i in maxCut downTo minCut) {
            if (nameBytes[i] == '/'.code.toByte() && i < nameBytes.lastIndex) {
                return nameBytes.copyOfRange(0, i) to nameBytes.copyOfRange(i + 1, nameBytes.size)
            }
        }
        return null
    }

    /** Запись PAX `"<длина> <ключ>=<значение>\n"`, где длина учитывает собственные цифры. */
    private fun paxRecord(key: String, value: String): ByteArray {
        val payload = " $key=$value\n".encodeToByteArray().size
        var length = payload + 1
        while (length.toString().length + payload != length) length = length.toString().length + payload
        return "$length $key=$value\n".encodeToByteArray()
    }

    /**
     * Служебное имя PAX-заголовка читатели не используют; берём его только из ASCII, чтобы обрезка по
     * длине поля не оставила неполную UTF-8 последовательность.
     */
    private fun paxHeaderName(nameBytes: ByteArray): ByteArray {
        val ascii = fallbackName(nameBytes, isDir = false).map { byte ->
            if (byte in ASCII_PRINTABLE) byte else '_'.code.toByte()
        }.toByteArray()
        return "PaxHeaders/".encodeToByteArray() +
            ascii.copyOfRange(0, minOf(ascii.size, NAME_FIELD - PAX_HEADERS_PREFIX_BYTES))
    }

    /** Последние байты пути без разрыва UTF-8 символа: имя для читателей без поддержки PAX. */
    private fun fallbackName(nameBytes: ByteArray, isDir: Boolean): ByteArray {
        val trimmed = if (isDir) nameBytes.copyOfRange(0, nameBytes.size - 1) else nameBytes
        var start = (trimmed.size - (NAME_FIELD - 1)).coerceAtLeast(0)
        while (start < trimmed.size && (trimmed[start].toInt() and 0xC0) == 0x80) start++
        val tail = trimmed.copyOfRange(start, trimmed.size)
        return if (isDir) tail + '/'.code.toByte() else tail
    }

    private fun writePadding(sink: okio.BufferedSink, size: Long) {
        val pad = (TAR_BLOCK - size % TAR_BLOCK) % TAR_BLOCK
        if (pad > 0) sink.write(ByteArray(pad.toInt()))
    }

    private fun writeOctal(buf: ByteArray, offset: Int, length: Int, value: String) {
        require(value.length < length) { "Value does not fit the ustar field" }
        val bytes = value.padStart(length - 1, '0').encodeToByteArray()
        bytes.copyInto(buf, offset, 0, bytes.size)
        buf[offset + length - 1] = 0
    }

    private fun relativePath(root: String, child: String): String {
        val prefix = root.replace('\\', '/').trimEnd('/') + "/"
        val normalized = child.replace('\\', '/')
        require(normalized.startsWith(prefix)) { "Archive entry is outside its root" }
        return normalized.removePrefix(prefix)
    }

    private fun joinPath(root: String, rel: String): String {
        val sep = if ('\\' in root) '\\' else '/'
        return if (root.endsWith(sep)) "$root$rel" else "$root$sep$rel"
    }

    private data class TarEntry(val name: String, val size: Long, val isDir: Boolean)

    private companion object {
        const val TAR_BLOCK = 512
        const val NAME_FIELD = 100
        const val PREFIX_FIELD = 155
        const val PAX_HEADERS_PREFIX_BYTES = 11
        const val MAX_PATH_BYTES = 255
        val ASCII_PRINTABLE: IntRange = 0x20..0x7E
        const val REGULAR = '0'
        const val DIRECTORY = '5'
        const val PAX_HEADER = 'x'
        val EXCLUDED_FROM_ARCHIVE = setOf("structure-core.json", "structure-user.json")
    }
}
