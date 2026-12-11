package com.dsbuilder.ds.designsystems.presentation

import kotlinx.serialization.Serializable

/** Полный отправленный снимок Markdown и токен его прочитанной основы. */
@Serializable
data class SaveDesignDocumentRequest(
    /** Полный отправленный снимок исходника. */
    val content: String,
    /** Токен подтверждённой основы. */
    val editToken: String,
)
