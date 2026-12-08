package com.dsbuilder.ds.core.data

import com.dsbuilder.ds.core.application.DsRequestContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager

internal fun configureJournalMutation(context: DsRequestContext) {
    TransactionManager.current().exec(
        "SELECT set_config('ds.journal_action_id', " +
            "COALESCE(NULLIF(current_setting('ds.journal_action_id', true), ''), ?), true)",
        listOf(
            org.jetbrains.exposed.v1.core.TextColumnType() to
                if (context.journalBatch) java.util.UUID.randomUUID().toString() else "",
        ),
    )
    if (context.journalCreationTokens.isNotEmpty()) {
        TransactionManager.current().exec(
            "SELECT set_config('ds.journal_creation_tokens', ?, true)",
            listOf(TextColumnType() to context.journalCreationTokens.joinToString(",", "{", "}")),
        )
    }
    if (context.journalOrigins.isNotEmpty()) {
        val origins = JsonArray(
            context.journalOrigins.map { origin ->
                JsonObject(
                    mapOf(
                        "tokenId" to JsonPrimitive(origin.tokenId.toString()),
                        "tenantId" to JsonPrimitive(origin.tenantId.toString()),
                        "platform" to JsonPrimitive(origin.platform),
                        "mode" to JsonPrimitive(origin.mode),
                    ),
                )
            },
        )
        TransactionManager.current().exec(
            "SELECT set_config('ds.journal_origins', COALESCE((SELECT jsonb_agg(DISTINCT value)::text " +
                "FROM jsonb_array_elements(COALESCE(NULLIF(current_setting('ds.journal_origins', true), ''), " +
                "'[]')::jsonb || ?::jsonb)), '[]'), true)",
            listOf(TextColumnType() to origins.toString()),
        )
    }
}
