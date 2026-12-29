package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsResult

/** Читает и проверяет исходный архив до открытия транзакции. */
fun interface ThemeArchiveReader {
    /** Разбирает ограниченный архив либо возвращает диагностику. */
    suspend fun read(archive: ByteArray): DsResult<ParsedDesignSystemArchive>
}
