@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.dsbuilder.frontend.cli

import com.dsbuilder.frontend.core.process.isAbsolutePath
import com.dsbuilder.frontend.core.process.parentOfAbsolutePath
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKStringFromUtf16
import okio.BufferedSink
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.buffer
import platform.windows.CloseHandle
import platform.windows.CreateFileW
import platform.windows.DeleteFileW
import platform.windows.ERROR_FILE_NOT_FOUND
import platform.windows.ERROR_PATH_NOT_FOUND
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.FILE_ATTRIBUTE_REPARSE_POINT
import platform.windows.FILE_FLAG_BACKUP_SEMANTICS
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.GetFileAttributesW
import platform.windows.GetFinalPathNameByHandleW
import platform.windows.GetLastError
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.MOVEFILE_REPLACE_EXISTING
import platform.windows.MOVEFILE_WRITE_THROUGH
import platform.windows.MoveFileExW
import platform.windows.OPEN_EXISTING
import platform.windows.RemoveDirectoryW

/** Файловый адаптер Windows на системной реализации Okio с Unicode-путями. */
internal object WindowsWorkspaceFileSystem : WorkspaceFileSystem {
    private val system: FileSystem = FileSystem.SYSTEM

    override fun currentWorkingDirectory(): String = system.canonicalize(".".toPath()).toString()

    override fun parent(path: String): String? = parentOfAbsolutePath(absolutePath(path))

    override fun resolve(parent: String, child: String): String =
        absolutePath(if (isAbsolutePath(child)) child else "${parent.trimEnd('\\', '/') }\\$child")

    override fun absolutePath(path: String): String {
        return normalizedAbsoluteWindowsPath(path, currentWorkingDirectory())
    }

    // CRT _fullpath (Okio canonicalize) не разрешает junction и символические ссылки.
    override fun canonicalPath(path: String): String = memScoped {
        val handle = CreateFileW(
            path,
            0u,
            (FILE_SHARE_READ or FILE_SHARE_WRITE or FILE_SHARE_DELETE).toUInt(),
            null,
            OPEN_EXISTING.toUInt(),
            FILE_FLAG_BACKUP_SEMANTICS.toUInt(),
            null,
        )
        check(handle != INVALID_HANDLE_VALUE) { "Cannot open $path: Windows error ${GetLastError()}" }
        try {
            val size = GetFinalPathNameByHandleW(handle, null, 0u, 0u)
            check(size > 0u) { "Cannot resolve $path: Windows error ${GetLastError()}" }
            val buffer = allocArray<UShortVar>(size.toInt())
            val length = GetFinalPathNameByHandleW(handle, buffer, size, 0u)
            check(length in 1u until size) { "Cannot resolve $path: Windows error ${GetLastError()}" }
            val resolved = buffer.toKStringFromUtf16().removePrefix("\\\\?\\")
            if (resolved.startsWith("UNC\\")) "\\\\" + resolved.removePrefix("UNC\\") else resolved
        } finally {
            CloseHandle(handle)
        }
    }

    override fun deleteRecursively(path: String) {
        val attributes = GetFileAttributesW(path)
        if (attributes == UInt.MAX_VALUE) {
            val code = GetLastError()
            check(code == ERROR_FILE_NOT_FOUND.toUInt() || code == ERROR_PATH_NOT_FOUND.toUInt()) {
                "Cannot inspect $path: Windows error $code"
            }
            return
        }
        val directory = attributes and FILE_ATTRIBUTE_DIRECTORY.toUInt() != 0u
        val reparsePoint = attributes and FILE_ATTRIBUTE_REPARSE_POINT.toUInt() != 0u
        if (directory && !reparsePoint) listFiles(path).forEach(::deleteRecursively)
        val deleted = if (directory) RemoveDirectoryW(path) else DeleteFileW(path)
        check(deleted != 0) { "Cannot remove $path: Windows error ${GetLastError()}" }
    }

    override fun exists(path: String): Boolean = system.exists(path.toPath())

    override fun isDirectory(path: String): Boolean = system.metadataOrNull(path.toPath())?.isDirectory == true

    override fun createDirectories(path: String) {
        system.createDirectories(path.toPath())
    }

    override fun listFiles(path: String): List<String> =
        system.list(path.toPath()).map { it.toString() }

    override fun readText(path: String): String = readBytes(path).decodeToString()

    override fun readBytes(path: String): ByteArray = system.read(path.toPath()) { readByteArray() }

    override fun writeText(path: String, text: String) {
        writeBytes(path, text.encodeToByteArray())
    }

    override fun writeBytes(path: String, bytes: ByteArray) {
        system.write(path.toPath()) { write(bytes) }
    }

    override fun atomicReplace(source: String, target: String) {
        check(MoveFileExW(source, target, (MOVEFILE_REPLACE_EXISTING or MOVEFILE_WRITE_THROUGH).toUInt()) != 0) {
            "Cannot replace $target: Windows error ${GetLastError()}"
        }
    }

    override fun sink(path: String): BufferedSink = system.sink(path.toPath()).buffer()

    override fun deleteFile(path: String) {
        system.delete(path.toPath(), mustExist = false)
    }
}
