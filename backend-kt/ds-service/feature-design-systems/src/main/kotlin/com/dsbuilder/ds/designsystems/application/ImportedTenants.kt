package com.dsbuilder.ds.designsystems.application

import java.util.UUID

/** Результат импорта тем в существующую дизайн-систему. */
data class ImportedTenants(
    /** Дизайн-система. */
    val designSystemId: UUID,
    /** Созданные темы в порядке архива. */
    val tenants: List<ImportedTenant>,
)
