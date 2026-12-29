package com.dsbuilder.ds.designsystems.application

/** Записанный ZIP. */
class WrittenArchive(
    /** Содержимое ZIP. */
    val bytes: ByteArray,
    /** Число записей. */
    val entries: Int,
    /** Сумма распакованных данных. */
    val unpackedBytes: Long,
    /** Размер наибольшей записи. */
    val largestEntry: Long,
)
