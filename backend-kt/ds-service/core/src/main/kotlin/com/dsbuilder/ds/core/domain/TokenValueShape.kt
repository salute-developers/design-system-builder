package com.dsbuilder.ds.core.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Каноническая форма записи значений токенов, общая для тем и отдельных значений. */
object TokenValueShape {
    /**
     * Оборачивает одиночный объект или непустую строку в массив, сохраняя содержимое без разбора строки как JSON.
     * Готовые массивы, отсутствие, JSON `null`, пустая строка и остальные примитивы не меняются.
     * Преобразование формы не заменяет предметную проверку допустимости значения для типа токена или палитры.
     */
    fun canonical(value: JsonElement?): JsonElement? = when {
        value is JsonObject -> JsonArray(listOf(value))
        value is JsonPrimitive && value.isString && value.content.isNotEmpty() -> JsonArray(listOf(value))
        else -> value
    }
}
