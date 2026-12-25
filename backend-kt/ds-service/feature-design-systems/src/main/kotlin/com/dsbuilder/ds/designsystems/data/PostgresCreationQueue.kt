package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.SeedPlatforms
import com.dsbuilder.ds.designsystems.application.CreateDesignSystem
import com.dsbuilder.ds.designsystems.application.CreationOperation
import com.dsbuilder.ds.designsystems.application.CreationQueue
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.ResultSet
import java.util.UUID

/** Все обновления воркера ограждены идентификатором аренды; блокировка строки удерживается до фиксации ДС. */
internal class PostgresCreationQueue(private val webChannel: String) : CreationQueue {
    private val table = "design_system_creation_operations"

    private fun <T> query(sql: String, vararg args: Any?, read: (ResultSet) -> T): T? =
        TransactionManager.current().exec(
            sql,
            args.map { TextColumnType() to it?.toString() },
            explicitStatementType = StatementType.SELECT,
        ) { if (it.next()) read(it) else null }

    private fun readOperation(rs: ResultSet) = CreationOperation(
        id = rs.getObject("id", UUID::class.java),
        project = rs.getString("project_id"),
        actor = rs.getString("actor_id"),
        admin = rs.getBoolean("is_admin"),
        key = rs.getString("request_key"),
        hash = rs.getString("request_hash"),
        command = CreateDesignSystem(rs.getString("name"), rs.getString("project_name"), rs.getString("description")),
        platforms = SeedPlatforms(rs.getBoolean("seed_compose"), rs.getBoolean("seed_web")),
        channel = rs.getString("channel"),
        after = rs.getObject("cursor_id", UUID::class.java),
        candidate = rs.getObject("candidate_id", UUID::class.java),
        state = rs.getString("state"),
        status = rs.getObject("status") as? Int,
        body = rs.getString("body"),
        oauthClient = rs.getString("oauth_client"),
        webChannel = rs.getString("web_channel"),
        webCandidate = rs.getObject("web_candidate_id", UUID::class.java),
        webAfter = rs.getObject("web_cursor_id", UUID::class.java),
    )

    override fun enqueue(
        context: DsRequestContext,
        command: CreateDesignSystem,
        key: String,
        hash: String,
        channel: String,
        oauthClient: String?,
        platforms: SeedPlatforms,
    ): CreationOperation {
        val existing = query(
            "SELECT * FROM $table WHERE project_id=? AND request_key=?",
            context.projectId.value,
            key,
            read = ::readOperation,
        )
        if (existing != null) return existing
        query(
            "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
            "idempotency:${context.projectId.value}:$key",
        ) { true }
        return requireNotNull(
            query(
                """INSERT INTO $table (id, project_id, actor_id, is_admin, request_key, request_hash,
                name, project_name, description, channel, oauth_client, web_channel,
                seed_compose, seed_web, state, status, body)
                SELECT ?::uuid, ?, coalesce(saved.actor_id, ?), ?::boolean, ?,
                    CASE WHEN saved.operation <> 'create-design-system' THEN '' ELSE coalesce(saved.request_hash, ?) END,
                    ?, ?, ?, ?, ?, ?, ?::boolean, ?::boolean,
                    CASE WHEN saved.response_status IS NULL THEN 'pending' ELSE 'succeeded' END,
                    saved.response_status, saved.response_body
                FROM (SELECT 1) AS seed LEFT JOIN idempotent_requests saved ON saved.project_id=?
                    AND saved.idempotency_key=?
                ON CONFLICT (project_id, request_key) DO UPDATE SET request_key = EXCLUDED.request_key RETURNING *""",
                UUID.randomUUID(),
                context.projectId.value,
                context.actorId,
                context.globalAdmin,
                key,
                hash,
                command.name,
                command.projectName,
                command.description,
                channel,
                oauthClient,
                webChannel,
                platforms.compose,
                platforms.web,
                context.projectId.value,
                key,
                read = ::readOperation,
            ),
        )
    }

    override fun find(id: UUID, project: String, actor: String) =
        query(
            "SELECT * FROM $table WHERE id=?::uuid AND project_id=? AND actor_id=?",
            id,
            project,
            actor,
            read = ::readOperation,
        )

    override fun claim(owner: UUID) = query(
        """UPDATE $table SET owner=?::uuid, web_channel=coalesce(web_channel, ?), state='running',
        lease_until=now()+interval '30 seconds' WHERE id=(SELECT id FROM $table WHERE status IS NULL AND
        (lease_until IS NULL OR lease_until < now()) ORDER BY queued_at, id LIMIT 1 FOR UPDATE SKIP LOCKED)
        RETURNING *""",
        owner,
        webChannel,
        read = ::readOperation,
    )

    override fun lock(id: UUID, owner: UUID) = query(
        "SELECT id FROM $table WHERE id=?::uuid AND owner=?::uuid AND status IS NULL FOR UPDATE", id, owner,
    ) { true } == true

    override fun defer(id: UUID, owner: UUID) {
        query(
            """UPDATE $table SET state='pending', owner=NULL, queued_at=now(), lease_until=now()+interval '1 second'
            WHERE id=?::uuid AND owner=?::uuid AND status IS NULL RETURNING id""",
            id,
            owner,
        ) { true }
    }

    override fun selectCandidate(id: UUID, owner: UUID, candidate: UUID, web: Boolean) {
        val candidateColumn = if (web) "web_candidate_id" else "candidate_id"
        check(
            query(
                "UPDATE $table SET $candidateColumn=?::uuid WHERE id=?::uuid AND owner=?::uuid RETURNING id",
                candidate, id, owner,
            ) { true } == true,
        )
    }

    override fun advance(id: UUID, owner: UUID, diagnostic: String, web: Boolean) {
        val prefix = if (web) "web_" else ""
        query(
            """UPDATE $table SET ${prefix}cursor_id=${prefix}candidate_id, ${prefix}candidate_id=NULL, body=?,
                owner=NULL, lease_until=NULL, queued_at=now()
            WHERE id=?::uuid AND owner=?::uuid AND status IS NULL RETURNING id""",
            diagnostic,
            id,
            owner,
        ) { true }
    }

    override fun finish(id: UUID, owner: UUID, status: Int, body: String) {
        query(
            """UPDATE $table SET status=?::integer, body=?, state=?, owner=NULL, lease_until=NULL
            WHERE id=?::uuid AND owner=?::uuid AND status IS NULL RETURNING id""",
            status,
            body,
            if (status == 201) "succeeded" else "failed",
            id,
            owner,
        ) { true }
    }
}
