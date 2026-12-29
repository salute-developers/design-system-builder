package com.dsbuilder.ds.themes.application

import com.dsbuilder.ds.themes.domain.palette.ArchivedTenantPalette
import kotlinx.serialization.json.JsonElement
import java.util.UUID

/**
 * Данные темы из архива дизайн-системы, которых нет в общем входе создания: палитра, признаки значений и хранимая
 * форма значений. Пакетная запись `PUT token-values` признаки по-прежнему не принимает.
 */
data class ArchivedTenantInput(
    /** Палитра темы; `null` — палитра по общему шаблону. */
    val palette: ArchivedTenantPalette?,
    /** Имя определения в нижнем регистре → идентификатор, для привязок палитры. */
    val tokenIds: Map<String, UUID>,
    /** Признаки значений по адресу. */
    val flags: Map<TenantValueKey, ArchivedValueFlags> = emptyMap(),
    /** Хранимая форма значения по адресу; применяется, если раскрывается в значение файла. */
    val stored: Map<TenantValueKey, JsonElement> = emptyMap(),
)
