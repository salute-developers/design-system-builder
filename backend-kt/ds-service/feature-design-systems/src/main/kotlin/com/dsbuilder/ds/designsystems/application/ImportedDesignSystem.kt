package com.dsbuilder.ds.designsystems.application

import java.util.UUID

/** Результат атомарного создания системы и темы. */
data class ImportedDesignSystem(
    /** Созданная система. */
    val designSystemId: UUID,
    /** Созданная тема. */
    val tenantId: UUID,
    /** Выбранное имя системы. */
    val name: String,
)
