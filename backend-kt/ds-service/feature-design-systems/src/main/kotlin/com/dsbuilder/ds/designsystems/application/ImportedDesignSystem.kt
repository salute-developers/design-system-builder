package com.dsbuilder.ds.designsystems.application

import java.util.UUID

/** Результат атомарного создания системы и всех тем архива. */
data class ImportedDesignSystem(
    /** Созданная система. */
    val designSystemId: UUID,
    /** Первая тема архива по порядку имён: клиент открывает её после импорта. */
    val tenantId: UUID,
    /** Выбранное имя системы. */
    val name: String,
    /** Созданные темы в порядке архива. */
    val tenants: List<ImportedTenant>,
)
