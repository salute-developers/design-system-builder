package com.dsbuilder.ds.designsystems.domain

import java.time.Instant
import java.util.UUID

/** Исходный текст документа на выбранной временной границе дизайн-системы. */
data class DesignDocument(
    /** Устойчивая идентичность документа. */
    val id: UUID,
    /** Исходный Markdown с переводами строк LF. */
    val content: String,
    /** Выбранная временная граница. */
    val versionId: UUID,
    /** Токен условной записи; отсутствует у публикации. */
    val editToken: DesignDocumentEditToken?,
    /** Время фактического изменения текста. */
    val updatedAt: Instant,
    /** Автор фактического изменения текста. */
    val updatedBy: String,
)
