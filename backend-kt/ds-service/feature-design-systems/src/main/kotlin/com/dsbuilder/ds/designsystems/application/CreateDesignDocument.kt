package com.dsbuilder.ds.designsystems.application

import java.util.UUID

/** Создание фиксированного файла в ожидаемом активном черновике. */
data class CreateDesignDocument(
    /** Дизайн-система создаваемого файла. */
    val designSystemId: UUID,
    /** Черновик, показанный пользователю. */
    val expectedDraftId: UUID,
)
