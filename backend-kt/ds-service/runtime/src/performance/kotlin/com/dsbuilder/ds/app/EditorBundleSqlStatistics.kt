package com.dsbuilder.ds.app

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.sql.Connection

/** Снимок серверной статистики только собственной БД, включая новые шаблоны между снимками. */
internal class EditorBundleSqlStatistics(private val connection: Connection) {
    data class Key(val user: Long, val query: Long, val topLevel: Boolean)
    data class Entry(
        val sql: String,
        val calls: Long,
        val executionMs: Double,
        val rows: Long,
        val hits: Long,
        val reads: Long,
    )

    fun snapshot(): Map<Key, Entry> = connection.createStatement().use { statement ->
        statement.executeQuery(
            "SELECT userid,queryid,toplevel,query,calls,total_exec_time,rows,shared_blks_hit,shared_blks_read " +
                "FROM pg_stat_statements WHERE dbid=(SELECT oid FROM pg_database WHERE datname=current_database()) " +
                "AND query NOT ILIKE '%pg_stat_statements%'",
        ).use { rows ->
            buildMap {
                while (rows.next()) {
                    put(
                        Key(rows.getLong(1), rows.getLong(2), rows.getBoolean(3)),
                        Entry(
                            rows.getString(4),
                            rows.getLong(5),
                            rows.getDouble(6),
                            rows.getLong(7),
                            rows.getLong(8),
                            rows.getLong(9),
                        ),
                    )
                }
            }
        }
    }

    companion object {
        fun difference(before: Map<Key, Entry>, after: Map<Key, Entry>): JsonArray = JsonArray(
            after.mapNotNull { (key, next) ->
                val previous = before[key] ?: Entry("", 0, 0.0, 0, 0, 0)
                val calls = next.calls - previous.calls
                check(calls >= 0) { "Статистика SQL сброшена во время измерения" }
                if (calls == 0L) return@mapNotNull null
                key to next.copy(
                    calls = calls,
                    executionMs = next.executionMs - previous.executionMs,
                    rows = next.rows - previous.rows,
                    hits = next.hits - previous.hits,
                    reads = next.reads - previous.reads,
                )
            }.sortedByDescending { it.second.executionMs }.map { (key, entry) ->
                buildJsonObject {
                    put("userId", JsonPrimitive(key.user))
                    put("queryId", JsonPrimitive(key.query.toString()))
                    put("topLevel", JsonPrimitive(key.topLevel))
                    put("query", JsonPrimitive(entry.sql))
                    put("calls", JsonPrimitive(entry.calls))
                    put("totalExecMs", JsonPrimitive(entry.executionMs))
                    put("meanExecMs", JsonPrimitive(entry.executionMs / entry.calls))
                    put("rows", JsonPrimitive(entry.rows))
                    put("sharedBlocksHit", JsonPrimitive(entry.hits))
                    put("sharedBlocksRead", JsonPrimitive(entry.reads))
                }
            },
        )
    }
}
