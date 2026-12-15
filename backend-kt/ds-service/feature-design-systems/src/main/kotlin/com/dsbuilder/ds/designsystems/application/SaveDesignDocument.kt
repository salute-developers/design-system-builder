package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.designsystems.domain.DesignDocumentEditToken
import java.util.UUID

/** Сохранение неизменяемого снимка ввода относительно прочитанной редакции. */
data class SaveDesignDocument(
    /** Дизайн-система изменяемого файла. */
    val designSystemId: UUID,
    /** Отправляемый снимок текста. */
    val content: String,
    /** Прочитанная идентичность, граница и редакция. */
    val editToken: DesignDocumentEditToken,
)
