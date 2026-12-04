package com.dsbuilder.ds.core.application

/** Объявление токена архива, выбираемое до создания исходной версии. */
data class ImportedTokenDefinition(
    /** Нормализованное имя без префикса режима. */
    val name: String,
    /** Тип, объявленный в meta.json. */
    val type: String,
    /** Подпись токена. */
    val displayName: String?,
    /** Описание токена. */
    val description: String?,
    /** Признак активности общего определения. */
    val enabled: Boolean,
)
