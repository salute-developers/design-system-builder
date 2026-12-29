package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.ds.designsystems.application.ImportedDesignSystem
import kotlinx.serialization.Serializable

/** Публичный результат импорта без внутренних сущностей БД. */
@Serializable
data class ThemeImportResponse(
    /** UUID созданной системы. */
    val designSystemId: String,
    /** UUID созданной темы. */
    val tenantId: String,
    /** Выбранное имя системы. */
    val name: String,
    /** Созданные темы в порядке архива. */
    val tenants: List<ImportedTenantResponse> = emptyList(),
) {
    companion object {
        /** Формирует DTO ответа. */
        fun from(value: ImportedDesignSystem) = ThemeImportResponse(
            value.designSystemId.toString(),
            value.tenantId.toString(),
            value.name,
            value.tenants.map { ImportedTenantResponse(it.id.toString(), it.name) },
        )
    }
}
