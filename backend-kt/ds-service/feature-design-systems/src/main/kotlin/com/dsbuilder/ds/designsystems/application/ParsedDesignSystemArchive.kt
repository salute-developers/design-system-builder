package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.ImportedTokenDefinition

/**
 * Разобранный архив дизайн-системы в раскладке `.sdds/tenants/` от `dsbuilder theme fetch`: темы в порядке имён без
 * учёта регистра. Имени дизайн-системы в архиве нет: его даёт запрос или имя файла.
 */
data class ParsedDesignSystemArchive(
    /** Темы архива. */
    val tenants: List<ParsedArchiveTenant>,
) {
    /** Объединённые объявления тем [selected]: первая по порядку тема задаёт подпись, описание и активность. */
    fun definitions(selected: List<ParsedArchiveTenant> = tenants): List<ImportedTokenDefinition> {
        val merged = linkedMapOf<String, ImportedTokenDefinition>()
        selected.forEach { tenant ->
            tenant.definitions.forEach { definition -> merged.putIfAbsent(definition.name.lowercase(), definition) }
        }
        return merged.values.toList()
    }
}
