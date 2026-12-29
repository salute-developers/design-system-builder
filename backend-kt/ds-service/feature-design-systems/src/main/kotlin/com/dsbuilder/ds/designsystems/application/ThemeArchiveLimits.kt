package com.dsbuilder.ds.designsystems.application

/** Лимиты архива дизайн-системы, общие для импорта и экспорта. */
object ThemeArchiveLimits {
    /** Максимальный размер сжатого архива и одной записи. */
    const val MAX_ARCHIVE_BYTES = 8 * 1024 * 1024

    /** Максимальное число записей ZIP: около 27 записей на тему и до 37 тем. */
    const val MAX_ENTRIES = 1024

    /** Максимальный размер распакованных данных. */
    const val MAX_UNPACKED_BYTES = 64 * 1024 * 1024
}
