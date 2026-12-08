package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.ds.designsystems.application.CreationOperation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Промежуточный отказ кандидата остаётся внутренним до завершения обхода. */
internal fun creationStatus(row: CreationOperation, json: Json) = buildJsonObject {
    put("id", row.id.toString())
    put("state", row.state)
    row.status?.let {
        put("status", it)
        put(if (it == 201) "system" else "error", json.parseToJsonElement(requireNotNull(row.body)))
    }
}
