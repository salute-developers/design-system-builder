package com.dsbuilder.ds.designsystems.domain

import java.util.UUID

/** Независимая от метаданных ДС редакция документа, включая его идентичность и границу. */
data class DesignDocumentEditToken(
    /** Устойчивая идентичность файла, меняющаяся после отката создания. */
    val documentId: UUID,
    /** Черновик, на котором прочитан документ. */
    val draftId: UUID,
    /** Техническая редакция внутри черновика. */
    val revision: Long,
) {
    init {
        require(revision >= 0) { "Document revision must not be negative" }
    }

    /** Непрозрачное транспортное представление без клиентской интерпретации. */
    fun encode(): String = "v1.$documentId.$draftId.$revision"

    companion object {
        /** Отклоняет неверный формат, неканонические UUID и отрицательную редакцию. */
        fun parse(value: String): DesignDocumentEditToken? {
            val parts = value.split('.')
            if (parts.size != 4 || parts[0] != "v1") return null
            return runCatching {
                DesignDocumentEditToken(UUID.fromString(parts[1]), UUID.fromString(parts[2]), parts[3].toLong())
                    .takeIf { it.encode() == value }
            }.getOrNull()
        }
    }
}
