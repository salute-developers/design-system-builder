package com.dsbuilder.ds.themes.application

import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import java.util.UUID

/**
 * Создание определений архива в существующей дизайн-системе; вызывается внутри транзакции импорта тем.
 * Определения получают расположение по умолчанию и запись создания в журнал, а все темы системы — начальные
 * значения новых определений.
 */
interface ArchivedDefinitionWriter {
    /** Блокирует мутации дизайн-системы для всех её тем. */
    suspend fun lock(designSystemId: UUID)

    /** Создаёт [definitions] и возвращает имя определения в нижнем регистре → UUID. */
    suspend fun create(designSystemId: UUID, definitions: List<ImportedTokenDefinition>): Map<String, UUID>
}
