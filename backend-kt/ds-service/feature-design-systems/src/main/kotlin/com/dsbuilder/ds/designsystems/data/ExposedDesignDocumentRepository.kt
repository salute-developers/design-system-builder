package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.data.SubjectMutationPaths
import com.dsbuilder.ds.core.data.lockDesignSystemMutation
import com.dsbuilder.ds.core.data.lockDraftSubject
import com.dsbuilder.ds.core.data.selectedVersionBoundarySql
import com.dsbuilder.ds.designsystems.application.CreateDesignDocument
import com.dsbuilder.ds.designsystems.application.DesignDocumentCreation
import com.dsbuilder.ds.designsystems.application.DesignDocumentRepository
import com.dsbuilder.ds.designsystems.application.SaveDesignDocument
import com.dsbuilder.ds.designsystems.domain.DesignDocument
import com.dsbuilder.ds.designsystems.domain.DesignDocumentEditToken
import java.time.Instant
import java.util.UUID

/** Хранит исходник в предметных редакциях, сериализуя только записи одного документа. */
class ExposedDesignDocumentRepository : DesignDocumentRepository {
    private val template = requireNotNull(javaClass.getResource("/templates/design.md")).readText()

    override suspend fun read(context: DsRequestContext, designSystemId: UUID): DesignDocument? = readDocument(
        designSystemId,
    )

    override suspend fun createFromTemplate(
        context: DsRequestContext,
        command: CreateDesignDocument,
    ): DsResult<DesignDocumentCreation> {
        lockDesignSystemMutation(command.designSystemId)
        val jdbc = BatchJdbc()
        // Пока документа нет, строка сущности ещё не может служить блокировкой первичного создания.
        jdbc.query(
            "SELECT pg_advisory_xact_lock(hashtextextended(CAST(? AS text), 774681))",
            command.designSystemId,
        )
        val boundary = boundary(command.designSystemId) ?: return DsResult.Failure(DsFailure.NotFound)
        if (boundary.id != command.expectedDraftId) return stale(boundary.id)
        val existing = readDocument(command.designSystemId)
        return if (existing != null) {
            DsResult.Success(DesignDocumentCreation(existing, false))
        } else {
            createDocument(command, boundary)
        }
    }

    private fun createDocument(
        command: CreateDesignDocument,
        boundary: DocumentBoundary,
    ): DsResult<DesignDocumentCreation> {
        val jdbc = BatchJdbc()
        val documentId = UUID.randomUUID()
        val name = jdbc.query(
            "SELECT name FROM design_system_revisions WHERE design_system_id = ? " +
                "AND version_sequence_number <= ? ORDER BY version_sequence_number DESC LIMIT 1",
            command.designSystemId,
            boundary.sequence,
        ).single().getValue("name").orEmpty()
        jdbc.query(
            "INSERT INTO design_system_documents(id, design_system_id) VALUES (?, ?)",
            documentId,
            command.designSystemId,
        )
        check(lockDraftSubject(command.designSystemId, "design-document", documentId))
        write(documentId, command.designSystemId, boundary, renderTemplate(name))
        return DsResult.Success(DesignDocumentCreation(requireNotNull(readDocument(command.designSystemId)), true))
    }

    override suspend fun save(context: DsRequestContext, command: SaveDesignDocument): DsResult<DesignDocument> {
        lockDesignSystemMutation(command.designSystemId)
        val boundary = boundary(command.designSystemId)
        return when {
            boundary == null -> DsResult.Failure(DsFailure.NotFound)
            boundary.id != command.editToken.draftId -> stale(boundary.id)
            !lockDraftSubject(command.designSystemId, "design-document", command.editToken.documentId) ->
                DsResult.Failure(DsFailure.NotFound)
            else -> saveLocked(command, boundary)
        }
    }

    private fun saveLocked(command: SaveDesignDocument, boundary: DocumentBoundary): DsResult<DesignDocument> {
        val current = readDocument(command.designSystemId)
        return when {
            current?.editToken != command.editToken ->
                DsResult.Failure(DsFailure.Conflict("DOCUMENT_EDIT_CONFLICT"))
            current.content == command.content -> DsResult.Success(current)
            else -> {
                write(current.id, command.designSystemId, boundary, command.content)
                DsResult.Success(requireNotNull(readDocument(command.designSystemId)))
            }
        }
    }

    override suspend fun initializeBaseline(designSystemId: UUID, name: String) {
        val jdbc = BatchJdbc()
        val baseline = jdbc.query(
            "SELECT id, sequence_number FROM design_system_versions WHERE design_system_id = ? AND status = 'baseline'",
            designSystemId,
        ).single()
        val documentId = UUID.randomUUID()
        jdbc.query(
            "INSERT INTO design_system_documents(id, design_system_id) VALUES (?, ?)",
            documentId,
            designSystemId,
        )
        write(
            documentId,
            designSystemId,
            DocumentBoundary(UUID.fromString(baseline.getValue("id")), baseline.getValue("sequence_number")!!.toLong()),
            renderTemplate(name),
        )
    }

    private fun boundary(designSystemId: UUID): DocumentBoundary? = BatchJdbc().query(
        "SELECT id, sequence_number FROM design_system_versions WHERE design_system_id = ? AND status = 'draft'",
        designSystemId,
    ).singleOrNull()?.let {
        DocumentBoundary(UUID.fromString(it.getValue("id")), it.getValue("sequence_number")!!.toLong())
    }

    private fun readDocument(designSystemId: UUID): DesignDocument? = BatchJdbc().read(
        """
        SELECT document.id, revision.content, boundary.id AS boundary_id, boundary.status,
               COALESCE(latest_edit.updated_at, revision.updated_at) AS updated_at,
               COALESCE(latest_edit.last_actor_id, 'system') AS actor_id,
               CASE WHEN latest_edit.design_system_version_id = boundary.id THEN latest_edit.revision
                    ELSE 0 END AS edit_revision
        FROM design_system_documents document
        JOIN design_system_versions boundary ON boundary.design_system_id = document.design_system_id
            AND ${selectedVersionBoundarySql("boundary")}
        JOIN LATERAL (
            SELECT * FROM design_system_document_revisions candidate
            WHERE candidate.document_id = document.id AND candidate.version_sequence_number <= boundary.sequence_number
            ORDER BY candidate.version_sequence_number DESC LIMIT 1
        ) revision ON NOT revision.deleted
        LEFT JOIN LATERAL (
            -- Откат может удалить строку текста, сохранив автора и время в состоянии границы.
            SELECT edit.design_system_version_id, edit.revision, edit.updated_at, edit.last_actor_id
            FROM design_system_versions edited
            JOIN entity_edit_states edit ON edit.design_system_version_id = edited.id
                AND edit.entity_type = 'design-document' AND edit.entity_id = document.id
            WHERE edited.design_system_id = document.design_system_id
                AND edited.sequence_number BETWEEN revision.version_sequence_number AND boundary.sequence_number
                AND edit.revision > 0
            ORDER BY edited.sequence_number DESC LIMIT 1
        ) latest_edit ON TRUE
        WHERE document.design_system_id = ?
        """.trimIndent(),
        designSystemId,
    ) { row ->
        val id = row.getObject("id", UUID::class.java)
        val boundaryId = row.getObject("boundary_id", UUID::class.java)
        DesignDocument(
            id,
            row.getString("content"),
            boundaryId,
            if (row.getString("status") == "draft") {
                DesignDocumentEditToken(id, boundaryId, row.getLong("edit_revision"))
            } else {
                null
            },
            row.getTimestamp("updated_at").toInstant(),
            row.getString("actor_id"),
        )
    }.singleOrNull()

    private fun write(documentId: UUID, owner: UUID, boundary: DocumentBoundary, content: String) {
        val jdbc = BatchJdbc()
        jdbc.query(
            "DELETE FROM design_system_document_revisions WHERE document_id = ? AND design_system_version_id = ?",
            documentId,
            boundary.id,
        )
        SubjectMutationPaths.with(setOf("/content")) {
            jdbc.query(
                "INSERT INTO design_system_document_revisions(document_id, design_system_id, " +
                    "design_system_version_id, version_sequence_number, content, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                documentId,
                owner,
                boundary.id,
                boundary.sequence,
                content,
                java.sql.Timestamp.from(Instant.now()),
            )
        }
    }

    private fun renderTemplate(name: String): String {
        val singleLineName = name.replace('\n', ' ').replace('\r', ' ')
        val escaped = if (autolinkMarker.containsMatchIn(singleLineName)) {
            // GFM распознаёт ссылки после снятия обратных косых черт, но не внутри code span.
            val backticks = backtickRun.findAll(singleLineName).maxOfOrNull { it.value.length } ?: 0
            val fence = "`".repeat(backticks + 1)
            "$fence $singleLineName $fence"
        } else {
            singleLineName.map { character ->
                if (character in MARKDOWN_PUNCTUATION) "\\$character" else character.toString()
            }.joinToString("")
        }
        return template.replace("{{name}}", escaped)
    }

    private fun stale(draftId: UUID) = DsResult.Failure(DsFailure.Conflict("DRAFT_STALE", draftId = draftId.toString()))
}

private data class DocumentBoundary(val id: UUID, val sequence: Long)

// CommonMark разрешает экранировать любой ASCII-знак пунктуации.
private const val MARKDOWN_PUNCTUATION = """!"#$%&'()*+,-./:;<=>?@[\]^_`{|}~"""

private val autolinkMarker = Regex("""https?://|www\.|@""", RegexOption.IGNORE_CASE)
private val backtickRun = Regex("`+")
