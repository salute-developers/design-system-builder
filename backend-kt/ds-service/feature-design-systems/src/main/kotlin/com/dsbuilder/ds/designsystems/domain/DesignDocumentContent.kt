package com.dsbuilder.ds.designsystems.domain

/** Общие ограничения исходного Markdown; форматирование и пробелы не изменяются. */
object DesignDocumentContent {
    /** Максимум байтов декодированного текста. */
    const val MAX_UTF8_BYTES: Int = 256 * 1024

    /** Единственная нормализация содержимого перед сравнением и сохранением. */
    fun normalize(value: String): String = value.replace("\r\n", "\n").replace('\r', '\n')

    /** Проверяет размер декодированного текста, а не длину JSON или число UTF-16 символов. */
    fun fits(value: String): Boolean = value.toByteArray(Charsets.UTF_8).size <= MAX_UTF8_BYTES
}
