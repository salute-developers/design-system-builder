package com.dsbuilder.ds.designsystems.application

/** Имя дизайн-системы из имени файла архива: без пути, расширения `.zip` и суффикса копии браузера ` (1)`. */
object ArchiveFileName {
    private val copySuffix = Regex("""\s*\(\d+\)$""")

    /** Имя без пути и расширения либо `null`, если от имени файла ничего не осталось. */
    fun designSystemName(fileName: String?): String? {
        val base = fileName?.substringAfterLast('/')?.substringAfterLast('\\')?.trim() ?: return null
        val withoutExtension = if (base.endsWith(".zip", ignoreCase = true)) base.dropLast(4) else base
        return withoutExtension.trim().replace(copySuffix, "").trim().takeIf(String::isNotEmpty)
    }
}
