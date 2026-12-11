package com.dsbuilder.documentation.ingestion.data

import com.dsbuilder.documentation.ingestion.application.AcceptanceResult.Accepted
import com.dsbuilder.documentation.ingestion.application.DocumentationBundleRepository
import com.dsbuilder.documentation.ingestion.application.UploadPlan
import com.dsbuilder.documentation.ingestion.domain.DocumentationBundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/** Exposed-репозиторий metadata bundle. */
class ExposedDocumentationBundleRepository(private val database: Database) : DocumentationBundleRepository {
    override suspend fun prepare(projectId: String, sha256: String, proposed: Accepted): UploadPlan {
        val tx = TransactionManager.current()
        tx.lockArchive(projectId, sha256)
        val key = listOf(TextColumnType() to projectId, TextColumnType() to sha256)
        val existing = tx.exec(
            """
                SELECT b.id AS bundle_id, j.id AS job_id, j.status,
                       p.id AS publication_id, p.status AS publication_status
                FROM documentation_bundles b
                JOIN ingestion_jobs j ON j.bundle_id = b.id
                LEFT JOIN documentation_publications p ON p.bundle_id = b.id
                WHERE b.project_id = ? AND b.sha256 = ? AND b.storage_deleted_at IS NULL
                ORDER BY CASE WHEN p.status = 'published' THEN 0
                              WHEN j.status NOT IN ('published', 'failed') THEN 1 ELSE 2 END,
                         b.uploaded_at DESC, b.id
                LIMIT 1 FOR UPDATE OF j
            """.trimIndent(),
            key,
        ) { rows ->
            if (rows.next()) {
                ExistingUpload(
                    Accepted(rows.getString("bundle_id"), rows.getString("job_id")),
                    rows.getString("status"),
                    rows.getString("publication_id"),
                    rows.getString("publication_status"),
                )
            } else {
                null
            }
        }
        if (existing != null) {
            tx.resumeIfNeeded(existing)
            return UploadPlan(existing.ids, requiresUpload = false)
        }
        tx.exec(
            """
                INSERT INTO documentation_upload_reservations (project_id, sha256, bundle_id, job_id)
                VALUES (?, ?, ?, ?) ON CONFLICT (project_id, sha256) DO NOTHING
            """.trimIndent(),
            key + listOf(TextColumnType() to proposed.bundleId, TextColumnType() to proposed.jobId),
        )
        val reserved = tx.exec(
            "SELECT bundle_id, job_id FROM documentation_upload_reservations WHERE project_id = ? AND sha256 = ?",
            key,
        ) { rows ->
            check(rows.next())
            Accepted(rows.getString(1), rows.getString(2))
        }
        return UploadPlan(checkNotNull(reserved), requiresUpload = true)
    }

    override suspend fun takeReservation(projectId: String, sha256: String, ids: Accepted): Boolean {
        val tx = TransactionManager.current()
        tx.lockArchive(projectId, sha256)
        // Резерв исчезает только при commit bundle/job. При rollback его ключ пригоден для повтора PUT.
        return tx.exec(
            """
                DELETE FROM documentation_upload_reservations
                WHERE project_id = ? AND sha256 = ? AND bundle_id = ? AND job_id = ?
                RETURNING bundle_id
            """.trimIndent(),
            listOf(projectId, sha256, ids.bundleId, ids.jobId).map { TextColumnType() to it },
            explicitStatementType = StatementType.SELECT,
        ) { it.next() } == true
    }

    private fun JdbcTransaction.lockArchive(projectId: String, sha256: String) {
        exec(
            "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
            listOf(TextColumnType() to "documentation-upload:$projectId:$sha256"),
        )
    }

    private fun JdbcTransaction.resumeIfNeeded(existing: ExistingUpload) {
        if (existing.publicationStatus == "superseded") {
            val publication = listOf(TextColumnType() to checkNotNull(existing.publicationId))
            val cancelled = exec(
                """
                    DELETE FROM publication_cleanup_jobs
                    WHERE publication_id = ? AND state = 'pending' AND attempt = 0
                    RETURNING publication_id
                """.trimIndent(),
                publication,
                explicitStatementType = StatementType.SELECT,
            ) { it.next() }
            check(cancelled == true) { "Cleanup of the previous snapshot has already started" }
            exec("UPDATE documentation_publications SET status = 'candidate' WHERE id = ?", publication)
        } else if (existing.jobStatus != "failed") {
            return
        }
        val job = listOf(TextColumnType() to existing.ids.jobId)
        exec("DELETE FROM processing_diagnostics WHERE job_id = ?", job)
        exec(
            """
                UPDATE ingestion_jobs SET status = 'accepted', current_step = 'accepted', attempt = 0,
                    worker_id = NULL, lease_until = NULL, heartbeat_at = NULL, started_at = NULL, finished_at = NULL,
                    progress_completed = 0, progress_processed = 0, progress_items_total = NULL,
                    failure_code = NULL, failure_message = NULL, failure_retryable = NULL, updated_at = now()
                WHERE id = ?
            """.trimIndent(),
            job,
        )
    }

    override suspend fun create(bundle: DocumentationBundle) {
        DocumentationBundlesTable.insert {
            it[id] = bundle.id
            it[projectId] = bundle.projectId
            it[designSystemId] = bundle.manifest.designSystemId
            it[designSystemVersion] = bundle.manifest.designSystemVersion
            it[platform] = bundle.manifest.platform
            it[schemaVersion] = bundle.manifest.schemaVersion
            it[storageBucket] = bundle.bucket
            it[storageKey] = bundle.storageKey
            it[sha256] = bundle.sha256
            it[compressedSize] = bundle.compressedSize
            it[uncompressedSize] = bundle.uncompressedSize
            it[originalFilename] = bundle.originalFilename
            it[manifestJson] = bundle.manifest.rawJson
            it[actorType] = bundle.actor.type.name.lowercase()
            it[actorId] = bundle.actor.actorId
            it[uploadedAt] = bundle.uploadedAt
        }
    }

    override suspend fun exists(bundleId: String): Boolean = withContext(Dispatchers.IO) {
        transaction(db = database) {
            DocumentationBundlesTable
                .select(DocumentationBundlesTable.id)
                .where { DocumentationBundlesTable.id eq bundleId }
                .limit(1)
                .any()
        }
    }
}

private data class ExistingUpload(
    val ids: Accepted,
    val jobStatus: String,
    val publicationId: String?,
    val publicationStatus: String?,
)
