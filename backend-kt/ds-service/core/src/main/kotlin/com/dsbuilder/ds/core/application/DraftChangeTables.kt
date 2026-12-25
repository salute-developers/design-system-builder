package com.dsbuilder.ds.core.application

/**
 * Имена таблиц и столбцов SQL одного типа версионируемой сущности. По ним отмена выбора журнала находит изменения
 * черновика, связанные с участником внешними ключами схемы.
 */
data class DraftChangeTables(
    /** Таблица устойчивых строк. */
    val stableTable: String,
    /** Столбец идентификатора устойчивой строки. */
    val stableId: String,
    /** Таблица редакций. */
    val revisionTable: String,
    /** Столбец редакции со ссылкой на устойчивую строку. */
    val revisionEntityId: String,
    /** Столбец версии дизайн-системы редакции. */
    val revisionVersionId: String,
    /** Столбец порядкового номера версии редакции. */
    val revisionSequenceNumber: String,
    /** Признак удаления сущности в редакции. */
    val revisionDeleted: String,
)
