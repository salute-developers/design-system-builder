package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DraftChangeHandler
import com.dsbuilder.ds.core.data.ExposedDraftChangeHandler
import org.jetbrains.exposed.v1.core.Table

internal object DesignDocumentsTable : Table("design_system_documents") {
    val id = uuid("id")
    val designSystemId = uuid("design_system_id")
    val name = text("name")
    override val primaryKey = PrimaryKey(id)
}

internal object DesignDocumentRevisionsTable : Table("design_system_document_revisions") {
    val documentId = uuid("document_id")
    val designSystemVersionId = uuid("design_system_version_id")
    val versionSequenceNumber = long("version_sequence_number")
    val content = text("content")
    val deleted = bool("deleted")
}

/** Подключает отдельную сущность документа к вычисляемому журналу и безопасному откату. */
fun designDocumentDraftChangeHandler(): DraftChangeHandler = ExposedDraftChangeHandler(
    entityType = "design-document",
    stableTable = DesignDocumentsTable,
    stableId = DesignDocumentsTable.id,
    stableDesignSystemId = DesignDocumentsTable.designSystemId,
    revisionTable = DesignDocumentRevisionsTable,
    revisionEntityId = DesignDocumentRevisionsTable.documentId,
    revisionVersionId = DesignDocumentRevisionsTable.designSystemVersionId,
    revisionSequenceNumber = DesignDocumentRevisionsTable.versionSequenceNumber,
    revisionDeleted = DesignDocumentRevisionsTable.deleted,
    stableValueColumns = listOf(DesignDocumentsTable.name),
    revisionValueColumns = listOf(DesignDocumentRevisionsTable.content),
)
