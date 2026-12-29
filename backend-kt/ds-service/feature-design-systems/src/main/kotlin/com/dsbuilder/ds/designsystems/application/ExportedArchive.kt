package com.dsbuilder.ds.designsystems.application

/** Готовый архив. */
data class ExportedArchive(
    /** Имя файла. */
    val fileName: String,
    /** Содержимое ZIP. */
    val bytes: ByteArray,
)
