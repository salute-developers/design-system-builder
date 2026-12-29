package com.dsbuilder.ds.designsystems.application

import kotlinx.serialization.json.JsonElement

/** Значение архива с координатой объявления. */
data class ImportedTokenValue(
    /** Нормализованное имя токена без режима. */
    val name: String,
    /** Платформа значения. */
    val platform: String,
    /** Режим либо отсутствие режима. */
    val mode: String?,
    /** Значение файла; web-цвета `rgb()`/`rgba()` уже переведены в HEX. */
    val value: JsonElement,
    /** Путь файла значений внутри ZIP, с папкой темы. */
    val path: String,
    /** Исходный ключ в JSON, включая префикс режима. */
    val key: String,
    /** Хранимая форма из `tenant.json.stored`, если экспорт её записал; применяется, если раскрывается в [value]. */
    val stored: JsonElement? = null,
    /** Нативное значение задано отдельно от web. */
    val overridden: Boolean = false,
    /** Подтема отвязана от режимов. */
    val detached: Boolean = false,
)
