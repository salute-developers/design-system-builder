package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.designsystems.domain.DesignDocument

/** Различает первое создание и чтение существующего файла без перезаписи шаблоном. */
data class DesignDocumentCreation(
    /** Созданный или уже существующий документ. */
    val document: DesignDocument,
    /** Признак первого создания для HTTP-статуса. */
    val created: Boolean,
)
