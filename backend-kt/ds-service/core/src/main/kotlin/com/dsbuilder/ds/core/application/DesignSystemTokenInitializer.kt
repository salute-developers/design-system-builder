package com.dsbuilder.ds.core.application

import java.util.UUID

/** Инициализирует эталонные определения токенов новой дизайн-системы. */
interface DesignSystemTokenInitializer {
    /** Создаёт отсутствующие определения токенов для [designSystemId]. */
    suspend fun initialize(designSystemId: UUID)

    /** Создаёт окончательный набор с объявлениями архива без промежуточного типа каталога. */
    suspend fun initialize(designSystemId: UUID, definitions: List<ImportedTokenDefinition>) {
        require(definitions.isEmpty()) { "Imported definitions are not supported" }
        initialize(designSystemId)
    }
}
