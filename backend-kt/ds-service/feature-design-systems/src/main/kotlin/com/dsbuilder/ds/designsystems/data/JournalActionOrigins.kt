package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.domain.JournalMutationOrigin
import com.dsbuilder.ds.designsystems.application.JournalActionPage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/** Дополняет страницу исходными полями команд одним пакетным чтением в текущей транзакции. */
internal fun withActionOrigins(
    result: DsResult<JournalActionPage>,
    boundary: UUID,
): DsResult<JournalActionPage> {
    if (result !is DsResult.Success) return result
    val ids = result.value.items.filter { it.grouped }.map { UUID.fromString(it.actionId.removePrefix("g_")) }
    if (ids.isEmpty()) return result
    val jdbc = BatchJdbc()
    val origins = jdbc.read(
        "SELECT action_id, origins::text FROM journal_actions " +
            "WHERE design_system_version_id=? AND action_id=ANY(?)",
        boundary,
        jdbc.uuids(ids),
    ) { row ->
        row.getObject(1, UUID::class.java) to Json.parseToJsonElement(row.getString(2)).jsonArray.map { value ->
            val item = value.jsonObject
            JournalMutationOrigin(
                UUID.fromString(item.getValue("tokenId").jsonPrimitive.content),
                UUID.fromString(item.getValue("tenantId").jsonPrimitive.content),
                item.getValue("platform").jsonPrimitive.content,
                item.getValue("mode").jsonPrimitive.content,
            )
        }
    }.toMap()
    return result.copy(
        value = result.value.copy(
            items = result.value.items.map { action ->
                action.copy(
                    origins = if (action.grouped) {
                        origins[UUID.fromString(action.actionId.removePrefix("g_"))].orEmpty()
                    } else {
                        emptyList()
                    },
                )
            },
        ),
    )
}
