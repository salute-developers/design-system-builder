package com.dsbuilder.ds.designsystems.data.imports

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry

/** Сверяет центральный каталог с локальными заголовками и реально прочитанными записями. */
internal class ZipDirectory(private val bytes: ByteArray) {
    private val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private val records = linkedMapOf<String, Record>()

    init {
        val end = endRecord()
        require(word(end + 4) == 0 && word(end + 6) == 0) { "Multi-volume ZIP is not supported" }
        val count = word(end + 10)
        require(count <= ZipThemeArchiveReader.MAX_ENTRIES) { ZipThemeArchiveReader.TOO_LARGE }
        require(count == word(end + 8)) { "Invalid ZIP entry count" }
        val start = number(end + 16)
        var cursor = start
        val limit = cursor + number(end + 12)
        require(cursor >= 0 && limit == end) { "Invalid ZIP directory offset" }
        repeat(count) {
            require(cursor + 46 <= limit && data.getInt(cursor) == 0x02014b50) { "Invalid ZIP directory entry" }
            val nameSize = word(cursor + 28)
            val next = cursor + 46 + nameSize + word(cursor + 30) + word(cursor + 32)
            require(next <= limit && word(cursor + 34) == 0) { "Invalid ZIP directory length" }
            val name = bytes.copyOfRange(
                cursor + 46,
                cursor + 46 + nameSize,
            ).decodeToString(throwOnInvalidSequence = true)
            val record = Record(number(cursor + 24), number(cursor + 20), unsigned(cursor + 16))
            verifyLocal(number(cursor + 42), cursor, nameSize, name, start)
            require(records.put(name, record) == null) { "Duplicate ZIP directory path" }
            cursor = next
        }
        require(cursor == limit) { "Invalid ZIP directory size" }
    }

    fun verify(entry: ZipEntry) {
        val record = records.remove(entry.name) ?: error("ZIP entry is missing from directory")
        require(
            entry.size == record.size.toLong() && entry.compressedSize == record.compressed.toLong() &&
                entry.crc == record.crc,
        ) { "ZIP entry differs from directory" }
    }

    fun complete() {
        require(records.isEmpty()) { "ZIP directory contains missing entries" }
    }

    private fun verifyLocal(offset: Int, directory: Int, nameSize: Int, name: String, localLimit: Int) {
        require(offset >= 0 && offset + 30 <= localLimit && data.getInt(offset) == 0x04034b50) {
            "Invalid ZIP local header"
        }
        require(
            word(offset + 26) == nameSize && word(offset + 6) == word(directory + 8) &&
                word(offset + 8) == word(directory + 10),
        ) { "ZIP header differs from directory" }
        val end = offset + 30 + nameSize
        require(end + word(offset + 28) <= localLimit) { "Invalid ZIP local filename" }
        require(bytes.copyOfRange(offset + 30, end).decodeToString(throwOnInvalidSequence = true) == name) {
            "ZIP local filename differs from directory"
        }
    }

    private fun endRecord(): Int {
        require(bytes.size >= 22) { "Missing ZIP end record" }
        return (maxOf(0, bytes.size - 65_557)..bytes.size - 22).lastOrNull { offset ->
            data.getInt(offset) == 0x06054b50 && offset + 22 + word(offset + 20) == bytes.size
        } ?: error("Missing ZIP end record")
    }

    private fun word(offset: Int): Int = data.getShort(offset).toInt() and 65535

    private fun unsigned(offset: Int): Long = data.getInt(offset).toLong() and 0xffffffffL

    private fun number(offset: Int): Int = unsigned(offset).also {
        require(it <= 64 * 1024 * 1024) { ZipThemeArchiveReader.TOO_LARGE }
    }.toInt()

    private data class Record(val size: Int, val compressed: Int, val crc: Long)
}
