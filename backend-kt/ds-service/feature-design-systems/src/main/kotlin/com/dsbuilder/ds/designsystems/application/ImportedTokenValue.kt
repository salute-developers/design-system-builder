package com.dsbuilder.ds.designsystems.application

import kotlinx.serialization.json.JsonElement

/** Значение архива с координатой объявления. */
data class ImportedTokenValue(
    /** Нормализованное имя токена. */
    val name: String,
    /** Платформа значения. */
    val platform: String,
    /** Режим либо отсутствие режима. */
    val mode: String?,
    /** Значение архива; web-цвета `rgb()`/`rgba()` уже переведены в HEX. */
    val value: JsonElement,
    /** Путь файла внутри ZIP. */
    val path: String,
    /** Исходный ключ в JSON, включая префикс режима. */
    val key: String,
)
