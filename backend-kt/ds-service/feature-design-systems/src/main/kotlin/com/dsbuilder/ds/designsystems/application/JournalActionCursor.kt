package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.designsystems.domain.JournalSubjectAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Последнее выданное действие внутри проверенной области и снимка. */
internal data class JournalActionCursor(val changedAt: Instant, val actionId: String, val indexed: Boolean = true) {
    val candidateKey: String
        get() = JournalSubjectAddress.parse(actionId)?.copy(path = null)?.actionId() ?: actionId

    fun encode(scope: String, snapshot: String, source: String?): String {
        val fields = listOf(
            binding(scope),
            source.orEmpty(),
            snapshot,
            changedAt.toString(),
            actionId,
            indexed.toString(),
        )
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            JsonArray(fields.map(::JsonPrimitive)).toString().toByteArray(Charsets.UTF_8),
        )
    }

    companion object {
        @Suppress("ReturnCount") // Ошибка области отличается от устаревшего снимка до чтения предметных данных.
        fun decode(cursor: String?, scope: String, snapshot: String, source: String?): DsResult<JournalActionCursor?> {
            if (cursor == null) return DsResult.Success(null)
            val fields = runCatching {
                require(cursor.length <= 8192 && cursor.matches(Regex("[A-Za-z0-9_-]+")))
                val raw = String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8)
                (Json.parseToJsonElement(raw) as JsonArray).map { it.jsonPrimitive.content }
            }.getOrNull()
            if (fields == null || fields.size != 6 || fields[1] != source.orEmpty()) return invalid()
            if (fields[0] != binding(scope)) {
                val sameOwner = fields[0].split('/').take(2) == scope.split('/').take(2)
                val drafts = !fields[2].endsWith("/published") && !snapshot.endsWith("/published")
                return if (sameOwner && drafts) stale() else invalid()
            }
            if (fields[2] != snapshot) return stale()
            val position = runCatching {
                val id = fields[4]
                val group = runCatching { UUID.fromString(id.removePrefix("g_")) }.getOrNull()
                val validGroup = group != null && id == "g_$group"
                require(JournalSubjectAddress.parse(id) != null || validGroup)
                require(fields[5] in setOf("true", "false"))
                JournalActionCursor(Instant.parse(fields[3]), id, fields[5].toBoolean())
            }.getOrNull() ?: return invalid()
            return DsResult.Success(position)
        }

        private fun binding(scope: String) = scope.split('/').take(3).joinToString("/")
        private fun invalid() = DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))
        private fun stale() = DsResult.Failure(DsFailure.Conflict("JOURNAL_SNAPSHOT_STALE"))
    }
}
