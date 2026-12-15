package com.dsbuilder.ds.designsystems.domain

/** Источник предметного изменения для списка и точных счётчиков. */
internal fun journalSource(entityType: String, tokenType: String?): String =
    if (entityType in TOKEN_ENTITIES) {
        JOURNAL_TOKEN_SOURCES[tokenType] ?: "sizes"
    } else {
        ENTITY_SOURCES[entityType] ?: ENTITY_SOURCES[entityType.substringBefore('-')] ?: "components"
    }

/** Закрытый набор фильтров и ключей сводки одного контракта журнала. */
internal val JOURNAL_SOURCES =
    setOf("themes", "palette", "colors", "typography", "sizes", "components", "documentation")

private val TOKEN_ENTITIES = setOf("token", "token-value")
internal val JOURNAL_TOKEN_SOURCES = mapOf(
    "color" to "colors",
    "gradient" to "colors",
    "typography" to "typography",
    "fontFamily" to "typography",
)
private val ENTITY_SOURCES = mapOf(
    "design-document" to "documentation",
    "tenant" to "themes",
    "palette" to "palette",
    "token" to "colors", // Пользовательские token-group.
)
