package com.dsbuilder.ds.core.data

import com.dsbuilder.ds.core.application.IdempotentRequestLookup
import com.dsbuilder.ds.core.application.IdempotentRequestRepository
import com.dsbuilder.ds.core.application.IdempotentResponse
import com.dsbuilder.ds.core.application.MAX_IDEMPOTENCY_KEY_LENGTH
import com.dsbuilder.ds.core.domain.ProjectId
import org.jetbrains.exposed.v1.core.IntegerColumnType
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager

/** PostgreSQL-хранилище результатов повторяемых запросов. */
class ExposedIdempotentRequestRepository : IdempotentRequestRepository {
    override suspend fun lookup(
        projectId: ProjectId,
        key: String,
        operation: String,
        requestHash: String,
        creationLease: java.util.UUID?,
    ): IdempotentRequestLookup {
        require(key.isNotBlank()) { "Idempotency key is required" }
        require(key.length <= MAX_IDEMPOTENCY_KEY_LENGTH) { "Idempotency key is too long" }
        val stored = peek(projectId, key, operation, requestHash, creationLease)
        if (stored != IdempotentRequestLookup.New) return stored
        lockDraftCoreSelection()
        val lockKey = "idempotency:${projectId.value}:$key"
        TransactionManager.current().exec(
            "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
            listOf(TextColumnType() to lockKey),
        )
        val found = peek(projectId, key, operation, requestHash, creationLease)
        if (found == IdempotentRequestLookup.New) requireRequestDesignSystemMutable()
        return found
    }

    /** Читает только уже сохранённый ответ до проверки существования ДС, не захватывая блокировку ключа. */
    suspend fun peek(
        projectId: ProjectId,
        key: String,
        operation: String,
        requestHash: String,
        creationLease: java.util.UUID? = null,
    ): IdempotentRequestLookup {
        val sql = """
            SELECT job.id, job.owner, job.state, coalesce(saved.operation, 'create-design-system') AS operation,
                coalesce(saved.request_hash, job.request_hash) AS request_hash,
                job.actor_id IS NULL OR job.actor_id = current_setting('ds.actor_id', true) AS owned,
                coalesce(saved.response_status, job.status) AS response_status,
                coalesce(saved.response_body, job.body) AS response_body, saved.response_mutation_metadata
            FROM (VALUES (?::text, ?::text)) AS requested(project_id, request_key)
            LEFT JOIN idempotent_requests saved ON saved.project_id=requested.project_id
                AND saved.idempotency_key=requested.request_key
            LEFT JOIN design_system_creation_operations job ON job.project_id=requested.project_id
                AND job.request_key=requested.request_key
            WHERE saved.request_hash IS NOT NULL OR job.id IS NOT NULL
        """.trimIndent()
        return TransactionManager.current().exec(
            sql,
            listOf(TextColumnType() to projectId.value, TextColumnType() to key),
        ) { rows ->
            if (!rows.next()) return@exec IdempotentRequestLookup.New
            if (!rows.getBoolean("owned") || rows.getString("operation") != operation ||
                rows.getString("request_hash") != requestHash
            ) {
                IdempotentRequestLookup.PayloadMismatch
            } else if (rows.getObject("response_status") == null) {
                if (creationLease != null && rows.getObject("owner", java.util.UUID::class.java) == creationLease) {
                    IdempotentRequestLookup.New
                } else {
                    val id = rows.getObject("id", java.util.UUID::class.java)
                    val body = kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(id.toString()))
                        put("state", kotlinx.serialization.json.JsonPrimitive(rows.getString("state")))
                    }
                    IdempotentRequestLookup.Replayed(IdempotentResponse(202, body.toString(), creationOperation = id))
                }
            } else {
                IdempotentRequestLookup.Replayed(
                    IdempotentResponse(
                        rows.getInt("response_status"),
                        rows.getString("response_body"),
                        rows.getString("response_mutation_metadata")?.takeIf(String::isNotEmpty),
                        rows.getString("response_mutation_metadata") != null,
                    ),
                )
            }
        } ?: IdempotentRequestLookup.New
    }

    override suspend fun save(
        projectId: ProjectId,
        key: String,
        actorId: String,
        operation: String,
        requestHash: String,
        response: IdempotentResponse,
    ) {
        require(key.length <= MAX_IDEMPOTENCY_KEY_LENGTH) { "Idempotency key is too long" }
        TransactionManager.current().exec(
            """
                INSERT INTO idempotent_requests(
                    project_id, idempotency_key, actor_id, operation, request_hash, response_status, response_body,
                    response_mutation_metadata
                ) VALUES (?, ?, ?, ?, ?, ?, ?, COALESCE(?, NULLIF(current_setting('ds.mutation_metadata', true), ''), ''))
            """.trimIndent(),
            listOf(
                TextColumnType() to projectId.value,
                TextColumnType() to key,
                TextColumnType() to actorId,
                TextColumnType() to operation,
                TextColumnType() to requestHash,
                IntegerColumnType() to response.status,
                TextColumnType() to response.body,
                TextColumnType() to response.mutationMetadata,
            ),
        )
    }
}
