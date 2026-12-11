package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.designsystems.domain.JOURNAL_TOKEN_SOURCES
import com.dsbuilder.ds.designsystems.domain.journalSource

/** Точный предварительный отбор источника по тем же типам, что использует предметный сборщик. */
internal class JournalSourceFilter(source: String?, entityTypes: Set<String>) {
    val needsTokenTypes = source in (JOURNAL_TOKEN_SOURCES.values + "sizes")
    val predicate: String = if (source == null) {
        "true"
    } else {
        val ordinary = entityTypes.filter { it !in TOKEN_TYPES && journalSource(it, null) == source }
        val untyped = "edits.entity_type=ANY(ARRAY[${literals(ordinary)}]::text[])"
        if (needsTokenTypes) {
            val known = JOURNAL_TOKEN_SOURCES.filterValues { it == source }.keys
            val typed = if (source == "sizes") {
                "(token.type IS NULL OR CAST(token.type AS text) NOT IN (${literals(JOURNAL_TOKEN_SOURCES.keys)}))"
            } else {
                "CAST(token.type AS text) IN (${literals(known)})"
            }
            "($untyped OR (edits.entity_type IN (${literals(TOKEN_TYPES)}) AND $typed))"
        } else {
            untyped
        }
    }

    private fun literals(values: Collection<String>) = values.joinToString(",") { "'${it.replace("'", "''")}'" }

    private companion object {
        val TOKEN_TYPES = setOf("token", "token-value")
    }
}
