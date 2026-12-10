package com.dsbuilder.ds.designsystems.presentation

import kotlinx.serialization.Serializable

/** Явное добавление отсутствующего документа только в показанный пользователю черновик. */
@Serializable
data class CreateDesignDocumentRequest(
    /** Черновик пустого состояния редактора. */
    val expectedDraftId: String,
)
