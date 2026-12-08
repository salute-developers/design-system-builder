package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.ds.designsystems.domain.DesignDocument
import kotlinx.serialization.Serializable

/** Исходник документа и согласованные метаданные выбранной границы. */
@Serializable
data class DesignDocumentResponse(
    /** Устойчивая идентичность документа. */
    val documentId: String,
    /** Фиксированное имя design.md. */
    val name: String,
    /** Исходный Markdown. */
    val content: String,
    /** Выбранная граница состояния. */
    val versionId: String,
    /** Выбрана неизменяемая публикация. */
    val readOnly: Boolean,
    /** Непрозрачный токен следующей условной записи. */
    val editToken: String?,
    /** Время фактической правки. */
    val updatedAt: String,
    /** Автор фактической правки. */
    val updatedBy: String,
) {
    companion object {
        /** Отделяет транспортное представление от доменных типов. */
        fun from(document: DesignDocument): DesignDocumentResponse = DesignDocumentResponse(
            document.id.toString(),
            "design.md",
            document.content,
            document.versionId.toString(),
            document.editToken == null,
            document.editToken?.encode(),
            document.updatedAt.toString(),
            document.updatedBy,
        )
    }
}
