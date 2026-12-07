package com.dsbuilder.ds.designsystems.domain

/** Источник предметного изменения для списка и точных счётчиков. */
internal fun journalSource(entityType: String, tokenType: String?): String =
    if (entityType in TOKEN_ENTITIES) {
        TOKEN_SOURCES[tokenType] ?: "sizes"
    } else {
        ENTITY_FAMILIES[entityType.substringBefore('-')] ?: "components"
    }

/** Закрытый набор фильтров и ключей сводки одного контракта журнала. */
internal val JOURNAL_SOURCES = setOf("themes", "palette", "colors", "typography", "sizes", "components")

private val TOKEN_ENTITIES = setOf("token", "token-value")
private val TOKEN_SOURCES = mapOf(
    "color" to "colors",
    "gradient" to "colors",
    "typography" to "typography",
    "fontFamily" to "typography",
)
private val ENTITY_FAMILIES = mapOf(
    "tenant" to "themes",
    "palette" to "palette",
    "token" to "colors", // Пользовательские token-group.
)
