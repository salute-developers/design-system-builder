package com.dsbuilder.ds.designsystems.data.imports

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.designsystems.application.ParsedDesignSystemArchive
import com.dsbuilder.ds.designsystems.application.ThemeArchiveLimits
import com.dsbuilder.ds.designsystems.application.ThemeArchiveReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/** Ограниченно читает ZIP в память без извлечения файлов в файловую систему. */
class ZipThemeArchiveReader : ThemeArchiveReader {
    override suspend fun read(archive: ByteArray): DsResult<ParsedDesignSystemArchive> = try {
        require(archive.size <= MAX_ARCHIVE_BYTES) { TOO_LARGE }
        ThemeArchiveParser(readFiles(archive)).parse()
    } catch (failure: IllegalArgumentException) {
        invalid(failure.message)
    } catch (failure: IllegalStateException) {
        invalid(failure.message)
    } catch (_: IOException) {
        invalid("Unreadable ZIP")
    }

    private fun readFiles(archive: ByteArray): Map<String, ByteArray> {
        val directory = ZipDirectory(archive)
        val files = linkedMapOf<String, ByteArray>()
        var total = 0
        var count = 0
        ZipInputStream(archive.inputStream()).use { zip ->
            val paths = hashSetOf<String>()
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++count <= MAX_ENTRIES) { TOO_LARGE }
                val path = entry.name.removeSuffix("/")
                validatePath(path)
                require(paths.add(path)) { "Duplicate ZIP path" }
                val bytes = readEntry(zip, MAX_UNPACKED_BYTES - total)
                directory.verify(entry)
                total += bytes.size
                if (!entry.isDirectory) files[entry.name] = bytes
            }
        }
        directory.complete()
        return files
    }

    private fun validatePath(path: String) {
        require(
            path.isNotBlank() && path.length <= 1024 && !path.startsWith('/') &&
                '\\' !in path && path.none(Char::isISOControl) &&
                path.split('/').none { it.isEmpty() || it == "." || it == ".." },
        ) { "Unsafe ZIP path" }
    }

    private fun readEntry(zip: ZipInputStream, remaining: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val size = zip.read(buffer)
            if (size < 0) break
            require(bytes.size() + size <= minOf(MAX_ARCHIVE_BYTES, remaining)) { TOO_LARGE }
            bytes.write(buffer, 0, size)
        }
        return bytes.toByteArray()
    }

    private fun invalid(message: String?) = DsResult.Failure(
        DsFailure.InvalidRequest(
            if (message == TOO_LARGE) TOO_LARGE else "THEME_ARCHIVE_INVALID",
            details = message?.substringBefore(':')?.takeIf { it.endsWith(".json") }
                ?.let { mapOf("path" to it) }.orEmpty(),
            message = message ?: "Некорректный архив темы",
        ),
    )

    companion object {
        /** Максимальный размер сжатого архива и одной записи. */
        const val MAX_ARCHIVE_BYTES = ThemeArchiveLimits.MAX_ARCHIVE_BYTES

        /** Максимальное число записей ZIP. */
        const val MAX_ENTRIES = ThemeArchiveLimits.MAX_ENTRIES

        /** Максимальный размер распакованных данных. */
        const val MAX_UNPACKED_BYTES = ThemeArchiveLimits.MAX_UNPACKED_BYTES

        /** Стабильный код превышения лимита. */
        const val TOO_LARGE = "THEME_ARCHIVE_TOO_LARGE"
    }
}
