package com.dsbuilder.ds.themes.presentation.colortokens

import kotlinx.serialization.Serializable

/** Явное исходное поле команды изменения цветового семейства. */
@Serializable
data class ColorTokenEditOriginRequest(
    /** Идентификатор определения. */
    val tokenId: String,
    /** Платформа поля. */
    val platform: String,
    /** Режим поля. */
    val mode: String,
)
