package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.application.DraftChangeCandidate
import com.dsbuilder.ds.core.application.DraftChangeDependencyValidator
import com.dsbuilder.ds.core.application.DraftChangeHandler
import com.dsbuilder.ds.core.application.DraftChangePolicy
import com.dsbuilder.ds.core.application.DraftChangeRevertDependents
import com.dsbuilder.ds.core.application.DraftSubjectChange
import com.dsbuilder.ds.core.application.DraftValueBatchOutcome
import com.dsbuilder.ds.core.application.DraftValueBatchRequest
import com.dsbuilder.ds.core.application.DraftValueBatchReverter
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.JournalCandidateProjection
import com.dsbuilder.ds.core.application.JournalProjectionHandler
import com.dsbuilder.ds.core.application.JournalProjectionScope
import com.dsbuilder.ds.core.application.JournalValuePresenter
import com.dsbuilder.ds.core.application.LiteralValueBatchParticipant
import com.dsbuilder.ds.core.application.ModelReadItems
import com.dsbuilder.ds.core.application.ModelReadQuery
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.core.data.BatchJdbc
import com.dsbuilder.ds.core.data.DraftRevertBatch
import com.dsbuilder.ds.core.data.JOURNAL_READ_STATEMENT_TIMEOUT
import com.dsbuilder.ds.core.data.checkDraftRevertConstraints
import com.dsbuilder.ds.core.data.discardRevertedEntityEditTracking
import com.dsbuilder.ds.core.data.literalValueBatchParticipants
import com.dsbuilder.ds.core.data.lockDesignSystemPublication
import com.dsbuilder.ds.core.data.lockDraftSubject
import com.dsbuilder.ds.core.data.modelReadJournalPage
import com.dsbuilder.ds.core.data.populatedDraftHandlers
import com.dsbuilder.ds.core.data.resolvedDraftRevision
import com.dsbuilder.ds.core.data.withJournalReadTimeout
import com.dsbuilder.ds.core.domain.JournalValuePresentation
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.application.DraftAddressTarget
import com.dsbuilder.ds.designsystems.application.DraftChangeBatchRevertResult
import com.dsbuilder.ds.designsystems.application.DraftChangeLimitExceededException
import com.dsbuilder.ds.designsystems.application.DraftChangeRepository
import com.dsbuilder.ds.designsystems.application.DraftChangeRevertTarget
import com.dsbuilder.ds.designsystems.application.DraftJournalRead
import com.dsbuilder.ds.designsystems.application.DraftTokenTargetPage
import com.dsbuilder.ds.designsystems.application.JournalActionCursor
import com.dsbuilder.ds.designsystems.application.JournalActionDetails
import com.dsbuilder.ds.designsystems.application.JournalActionPage
import com.dsbuilder.ds.designsystems.application.JournalActionSnapshot
import com.dsbuilder.ds.designsystems.application.JournalRevertSelection
import com.dsbuilder.ds.designsystems.application.JournalRevertSelectionPlan
import com.dsbuilder.ds.designsystems.application.countFor
import com.dsbuilder.ds.designsystems.application.counts
import com.dsbuilder.ds.designsystems.application.page
import com.dsbuilder.ds.designsystems.application.toFailure
import com.dsbuilder.ds.designsystems.application.withSummary
import com.dsbuilder.ds.designsystems.data.DraftJournalQueries.BoundaryRow
import com.dsbuilder.ds.designsystems.data.DraftJournalQueries.EditRow
import com.dsbuilder.ds.designsystems.data.DraftJournalQueries.boundary
import com.dsbuilder.ds.designsystems.data.DraftJournalQueries.editState
import com.dsbuilder.ds.designsystems.data.DraftJournalQueries.editStates
import com.dsbuilder.ds.designsystems.data.DraftJournalQueries.previousSequence
import com.dsbuilder.ds.designsystems.domain.ChangeOperation
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersionId
import com.dsbuilder.ds.designsystems.domain.DraftChange
import com.dsbuilder.ds.designsystems.domain.DraftChangeRevertResult
import com.dsbuilder.ds.designsystems.domain.JournalAction
import com.dsbuilder.ds.designsystems.domain.JournalActionCollector
import com.dsbuilder.ds.designsystems.domain.JournalPreview
import com.dsbuilder.ds.designsystems.domain.JournalRelatedSubject
import com.dsbuilder.ds.designsystems.domain.JournalRevertSubject
import com.dsbuilder.ds.designsystems.domain.JournalSubjectAddress
import com.dsbuilder.ds.designsystems.domain.draftChangeDisplayPaths
import com.dsbuilder.ds.designsystems.domain.draftChangePreview
import com.dsbuilder.ds.designsystems.domain.journalRevertOrder
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.nio.charset.StandardCharsets
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
/** PostgreSQL implementation of a journal computed from typed subject revision tables. */
class ExposedDraftChangeRepository(
    private val handlers: List<DraftChangeHandler> = listOf(designSystemDraftChangeHandler()),
    private val policies: List<DraftChangePolicy> = emptyList(),
    private val dependencies: List<DraftChangeDependencyValidator> = emptyList(),
    private val valueBatches: List<DraftValueBatchReverter> = emptyList(),
    private val journalProjections: List<JournalCandidateProjection> = emptyList(),
    private val valuePresenters: List<JournalValuePresenter> = emptyList(),
    private val revertDependents: List<DraftChangeRevertDependents> = emptyList(),
    private val journalReadTimeout: String = JOURNAL_READ_STATEMENT_TIMEOUT,
) : DraftChangeRepository {
    private val selectionDependents = revertDependents + ForeignKeyRevertDependents(handlers)

    @Suppress("ReturnCount") // Граница и курсор проверяются до выбора общего или индексного пути.
    override suspend fun actionPage(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        read: ModelReadQuery,
        source: String?,
    ): DsResult<JournalActionPage> = withJournalReadTimeout(journalReadTimeout) {
        val size = com.dsbuilder.ds.designsystems.application.journalPageSize(read, source)
            ?: return DsResult.Failure(DsFailure.InvalidRequest("INVALID_QUERY"))
        val target = boundary(projectId, systemAdmin, designSystemId, versionId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val revision = if (versionId == null) resolvedDraftRevision(target.id) else null
        val snapshot = "${target.id}/${revision ?: "published"}"
        val cursor = JournalActionCursor.decode(read.cursor, read.scope, snapshot, source).valueOr { return it }
        val summary = if (cursor == null) foldedSummary(designSystemId, versionId, target, source) else null
        if (summary != null && summary.countFor(source) == 0) {
            return DsResult.Success(summary)
        }
        if (cursor?.indexed != true && summary == null) {
            return withActionOrigins(
                actions(projectId, systemAdmin, designSystemId, versionId)?.page(read, source)
                    ?: DsResult.Failure(DsFailure.NotFound),
                target.id,
            )
        }
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        val scope = JournalActionReadScope(designSystemId.value, target.id, target.sequenceNumber, previous, snapshot)
        val reader = compactReader(designSystemId, target)
        val projection = journalProjections.singleOrNull { it.entityType == "token-value" && it.supports(policies) }
        val projectionScope = JournalProjectionScope(
            designSystemId.value,
            target.id,
            target.sequenceNumber,
            previous,
            null,
        )
        return withActionOrigins(
            JournalActionContinuationReader(
                scope,
                handlers.map { it.entityType }.toSet(),
                { addresses -> addressedChanges(target, designSystemId, previous, addresses) },
                reader::tokenTypes,
                ::valuePresentation,
                { group, type, after, limit -> projection?.page(projectionScope, group, type, after, limit) },
            ).read(read, source, cursor, size).withSummary(summary),
            target.id,
        )
    }

    override suspend fun actionPreviews(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        actionIds: List<String>,
    ): Map<String, JournalPreview> = withJournalReadTimeout(journalReadTimeout) {
        val addresses = actionIds.mapNotNull { id ->
            JournalSubjectAddress.parse(id)?.let { id to it }
        }.toMap()
        if (addresses.isEmpty()) return emptyMap()
        val target = boundary(projectId, systemAdmin, designSystemId, versionId) ?: return emptyMap()
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        val changes = addressedChanges(
            target,
            designSystemId,
            previous,
            addresses.values.map { it.entityType to it.entityId }.distinct(),
        ).associateBy { it.entityType to it.entityId }
        val tokenIds = changes.values.filter { it.entityType == "token-value" }.mapNotNull {
            ((it.currentValue ?: it.previousValue)?.get("token_id") as? JsonPrimitive)
                ?.content?.let(UUID::fromString)
        }.distinct()
        val types = compactReader(designSystemId, target).tokenTypes(tokenIds)
        return addresses.mapNotNull { (id, address) ->
            changes[address.entityType to address.entityId]?.let { change ->
                val presentation = valuePresentation(change, types)
                if (presentation == null) {
                    draftChangePreview(change, types, address.path)
                } else {
                    presentation.fields?.firstOrNull { it.id == address.path }?.let {
                        JournalPreview(it.id, it.before, it.after, it.label)
                    }
                }
            }?.let { id to it }
        }.toMap()
    }

    @Suppress("ReturnCount") // Проверки владельца, черновика и состава предшествуют первой мутации.
    override suspend fun revertAction(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        actionId: UUID,
        fingerprint: String,
    ): DsResult<Unit> {
        val target = lockedBoundary(projectId, systemAdmin, designSystemId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        if (target.id != draftId) return DsResult.Failure(DsFailure.Conflict("DRAFT_CHANGED"))
        val revision = BatchJdbc().read(
            "SELECT revision FROM journal_actions WHERE design_system_version_id=? AND action_id=?",
            draftId, actionId,
        ) { it.getLong(1) }.singleOrNull() ?: return DsResult.Failure(DsFailure.NotFound)
        if (fingerprint != "$actionId/$revision") {
            return DsResult.Failure(DsFailure.Conflict("JOURNAL_GROUP_STALE"))
        }
        val snapshot = "${target.id}/${resolvedDraftRevision(target.id)}"
        actionDetails(
            projectId,
            systemAdmin,
            designSystemId,
            null,
            "g_$actionId",
            snapshot,
            1,
            null,
        ).valueOr { return it }
        val members = BatchJdbc().read(
            "SELECT entity_type, entity_id FROM entity_edit_states " +
                "WHERE design_system_version_id=? AND journal_action_id=? ORDER BY entity_type, entity_id",
            draftId,
            actionId,
        ) { it.getString(1) to it.getObject(2, UUID::class.java) }
        if (members.isEmpty()) return DsResult.Failure(DsFailure.NotFound)
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        return JournalRevertGuard(target.id, actionId).execute(
            { revertJournalSubjects(projectId, systemAdmin, designSystemId, target, members) },
            { addresses -> addressedChanges(target, designSystemId, previous, addresses).isNotEmpty() },
        )
    }

    override suspend fun revertDraft(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
    ): DsResult<Unit> {
        val target = lockedBoundary(projectId, systemAdmin, designSystemId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        if (target.id != draftId || resolvedDraftRevision(draftId) != revision) {
            return DsResult.Failure(DsFailure.Conflict("DRAFT_CHANGED"))
        }
        val members = BatchJdbc().read(
            "SELECT entity_type, entity_id FROM entity_edit_states " +
                "WHERE design_system_version_id=? AND revision>0 ORDER BY entity_type, entity_id",
            draftId,
        ) { it.getString(1) to it.getObject(2, UUID::class.java) }.toMutableSet()
        compactReader(designSystemId, target).visitVisible { handler, batch ->
            batch.forEach { members.add(handler.entityType to it.entityId) }
        }
        return revertJournalSubjects(projectId, systemAdmin, designSystemId, target, members.toList())
    }

    @Suppress("ReturnCount") // Проверки границы и пустой выборки завершаются до первой мутации.
    override suspend fun revertSource(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
        source: String,
    ): DsResult<Unit> {
        val target = lockedBoundary(projectId, systemAdmin, designSystemId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        if (target.id != draftId || resolvedDraftRevision(draftId) != revision) {
            return DsResult.Failure(DsFailure.Conflict("DRAFT_CHANGED"))
        }
        // Используем ту же видимость и группировку, что и подтверждение первой страницы.
        val snapshot = actions(projectId, systemAdmin, designSystemId, null)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val selected = snapshot.actions.filter { source in it.sources }
        val members = linkedSetOf<Pair<String, UUID>>()
        selected.filterNot { it.grouped }.forEach { action ->
            members.add(action.entityType to action.entityId)
            action.relatedSubject?.let { members.add(it.entityType to it.entityId) }
        }
        val jdbc = BatchJdbc()
        selected.filter { it.grouped }.map { UUID.fromString(it.actionId.removePrefix("g_")) }
            .chunked(500).forEach { groups ->
                members.addAll(
                    jdbc.read(
                        "SELECT entity_type, entity_id FROM entity_edit_states " +
                            "WHERE design_system_version_id=? AND journal_action_id=ANY(?) " +
                            "ORDER BY entity_type, entity_id",
                        draftId,
                        jdbc.uuids(groups),
                    ) { it.getString(1) to it.getObject(2, UUID::class.java) },
                )
            }
        if (members.isEmpty()) return DsResult.Success(Unit)
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        // Отдельный маркер собирает все затронутые адреса, затем guard исключает подтверждённый состав.
        return JournalRevertGuard(target.id, UUID.randomUUID(), members).execute(
            { revertJournalSubjects(projectId, systemAdmin, designSystemId, target, members.toList()) },
            { addresses -> addressedChanges(target, designSystemId, previous, addresses).isNotEmpty() },
        )
    }

    override suspend fun planSelection(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
        selection: JournalRevertSelection,
    ): DsResult<JournalRevertSelectionPlan> {
        val planned = planSelected(projectId, systemAdmin, designSystemId, draftId, revision, selection)
            .valueOr { return it }.first
        return DsResult.Success(
            JournalRevertSelectionPlan(
                revision,
                planned.fingerprint(revision),
                planned.selected.size,
                planned.related,
                (planned.selected + planned.related).flatMapTo(sortedSetOf()) { it.sources },
                planned.blocked?.let(::failureCode),
            ),
        )
    }

    @Suppress("ReturnCount") // Расчёт, отпечаток и неотменяемость проверяются до первой мутации.
    override suspend fun revertSelection(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
        selection: JournalRevertSelection,
        fingerprint: String,
    ): DsResult<Unit> {
        val (planned, target) = planSelected(projectId, systemAdmin, designSystemId, draftId, revision, selection)
            .valueOr { return it }
        if (planned.fingerprint(revision) != fingerprint) {
            return DsResult.Failure(DsFailure.Conflict("REVERT_SELECTION_STALE"))
        }
        planned.blocked?.let { return DsResult.Failure(it) }
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        val members = planned.participants.keys
        return JournalRevertGuard(target.id, UUID.randomUUID(), members).execute(
            { revertSelected(projectId, systemAdmin, designSystemId, target, planned.participants) },
            { addresses -> addressedChanges(target, designSystemId, previous, addresses).isNotEmpty() },
        )
    }

    /** Состав выбора под блокировкой на подтверждённой редакции черновика. */
    @Suppress("ReturnCount") // Граница и редакция проверяются до первой пробы.
    private suspend fun planSelected(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
        selection: JournalRevertSelection,
    ): DsResult<Pair<JournalSelectionPlanResult.Planned, BoundaryRow>> {
        val target = lockedBoundary(projectId, systemAdmin, designSystemId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        if (target.id != draftId || resolvedDraftRevision(draftId) != revision) {
            return DsResult.Failure(DsFailure.Conflict("DRAFT_CHANGED"))
        }
        val snapshot = actionSnapshot(designSystemId, null, target)
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        val subjects = selectionSubjects(projectId, systemAdmin, designSystemId, target, previous)
        return when (
            val result = JournalSelectionPlanner(
                snapshot.actions,
                subjects,
                selectionDependents,
                designSystemId.value,
                target.id,
            ).plan(selection)
        ) {
            is JournalSelectionPlanResult.Failed -> DsResult.Failure(result.failure)
            is JournalSelectionPlanResult.Planned -> DsResult.Success(result to target)
        }
    }

    private suspend fun revertSelected(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        target: BoundaryRow,
        participants: Map<Pair<String, UUID>, Set<String>?>,
    ): DsResult<Unit> = revertJournalSubjects(
        projectId,
        systemAdmin,
        designSystemId,
        target,
        participants.keys.toList(),
        participants.mapNotNull { (address, paths) -> paths?.let { address to it } }.toMap(),
    )

    /** Порт планировщика выбора к текущему черновику. */
    private fun selectionSubjects(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        target: BoundaryRow,
        previous: Long,
    ): JournalSelectionSubjects {
        val jdbc = BatchJdbc()
        return JournalSelectionSubjects(
            groupMembers = { groupIds ->
                jdbc.read(
                    "SELECT entity_type, entity_id FROM entity_edit_states " +
                        "WHERE design_system_version_id=? AND journal_action_id=ANY(?) ORDER BY entity_type, entity_id",
                    target.id,
                    jdbc.uuids(groupIds.toList()),
                ) { it.getString(1) to it.getObject(2, UUID::class.java) }
            },
            groups = { addresses ->
                val wanted = addresses.toSet()
                jdbc.read(
                    "SELECT entity_type, entity_id, journal_action_id FROM entity_edit_states " +
                        "WHERE design_system_version_id=? AND journal_action_id IS NOT NULL AND entity_id=ANY(?)",
                    target.id,
                    jdbc.uuids(wanted.map { it.second }.distinct()),
                ) { (it.getString(1) to it.getObject(2, UUID::class.java)) to it.getObject(3, UUID::class.java) }
                    .filter { it.first in wanted }
                    .toMap()
            },
            visible = { addresses ->
                addressedChanges(target, designSystemId, previous, addresses.toList())
                    .mapTo(linkedSetOf()) { it.entityType to it.entityId }
            },
            probe = { participants ->
                JournalRevertGuard(target.id, UUID.randomUUID(), participants.keys).probe {
                    revertSelected(projectId, systemAdmin, designSystemId, target, participants)
                }
            },
        )
    }

    private suspend fun revertJournalSubjects(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        target: BoundaryRow,
        members: List<Pair<String, UUID>>,
        paths: Map<Pair<String, UUID>, Set<String>> = emptyMap(),
    ): DsResult<Unit> {
        val byType = handlers.associateBy { it.entityType }
        val subjects = members.mapNotNull { (type, id) -> byType[type]?.let { TrackedSubject(it, id) } }
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        // Пакетный путь значений восстанавливает запись целиком: частичные участники идут по путям.
        val whole = members.filterNot { it in paths }
        val result = inBatchSavepoint {
            val bulk = revertJournalValues(projectId, systemAdmin, designSystemId, target.id, whole).valueOr {
                return@inBatchSavepoint DraftChangeBatchRevertResult.Failed(
                    null,
                    DraftChangeRevertResult.DependencyConflict,
                )
            }
            val remaining = subjects.filter { (it.handler.entityType to it.entityId) !in bulk }
            val (tokenDefinitions, otherSubjects) = remaining.partition { it.handler.entityType == "token" }
            val definitions = tokenDefinitions.chunked(500).flatMap { batch ->
                addressedChanges(target, designSystemId, previous, batch.map { "token" to it.entityId })
                    .map(JournalRevertSubject::from)
            }
            val createdTokenIds = definitions.filter { it.created }
                .mapTo(hashSetOf()) { it.address.second.toString() }
            val plan = definitions + otherSubjects.chunked(500).flatMap { batch ->
                addressedChanges(
                    target,
                    designSystemId,
                    previous,
                    batch.map { it.handler.entityType to it.entityId },
                    createdTokenIds = createdTokenIds,
                )
                    .map(JournalRevertSubject::from)
            }
            val tracked = remaining.associateBy { it.handler.entityType to it.entityId }
            val ordered = journalRevertOrder(plan)
                .map { tracked.getValue(it) }
            revertInOrder(projectId, systemAdmin, designSystemId, target, previous, ordered, createdTokenIds, paths)
        }
        return when (result) {
            DraftChangeBatchRevertResult.Reverted -> DsResult.Success(Unit)
            is DraftChangeBatchRevertResult.Failed -> DsResult.Failure(result.result.toFailure(result.index))
        }
    }

    private suspend fun revertJournalValues(
        projectId: ProjectId,
        systemAdmin: Boolean,
        owner: DesignSystemId,
        boundary: UUID,
        members: List<Pair<String, UUID>>,
    ): DsResult<Set<Pair<String, UUID>>> {
        val handler = handlers.firstOrNull { it.entityType == "token-value" }
        val participants = literalValueBatchParticipants(listOfNotNull(handler) + policies + dependencies)
            ?: return DsResult.Success(emptySet())
        val reverted = mutableSetOf<Pair<String, UUID>>()
        val jdbc = BatchJdbc()
        for (chunk in members.filter { it.first == "token-value" }.chunked(200)) {
            val revisions = jdbc.read(
                "SELECT entity_id, revision FROM entity_edit_states WHERE design_system_version_id=? " +
                    "AND entity_type='token-value' AND entity_id=ANY(?)",
                boundary,
                jdbc.uuids(chunk.map { it.second }),
            ) { it.getObject(1, UUID::class.java) to it.getLong(2) }.toMap()
            val request = DraftValueBatchRequest(
                owner.value,
                boundary,
                projectId.value,
                systemAdmin,
                chunk.map { it.second to (revisions[it.second] ?: 0L) },
            )
            when (val outcome = revertValueBatch(request, participants)) {
                is DsResult.Success -> reverted.addAll(chunk)
                is DsResult.Failure -> return outcome
                null -> Unit
            }
        }
        return DsResult.Success(reverted)
    }

    override suspend fun actionDetails(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        actionId: String,
        snapshot: String,
        limit: Int,
        cursor: String?,
    ): DsResult<JournalActionDetails> = withJournalReadTimeout(journalReadTimeout) {
        val target = boundary(projectId, systemAdmin, designSystemId, versionId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        val revision = if (versionId == null) resolvedDraftRevision(target.id) else null
        val currentSnapshot = "${target.id}/${revision ?: "published"}"
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        val subjectAddress = JournalSubjectAddress.parse(actionId)
        val related = if (currentSnapshot == snapshot) {
            legacyRelatedSubject(projectId, systemAdmin, designSystemId, versionId, actionId)
        } else {
            null
        }
        val projection = journalProjections.singleOrNull { it.entityType == "token-value" && it.supports(policies) }
        val projectionScope = JournalProjectionScope(
            designSystemId.value,
            target.id,
            target.sequenceNumber,
            previous,
            null,
        )
        return JournalActionDetailReader(
            target.id,
            currentSnapshot,
            { group, after, size -> projection?.page(projectionScope, group, null, after, size) },
        ) { addresses ->
            val expanded = addresses + listOfNotNull(related?.let { it.entityType to it.entityId })
            addressedChanges(target, designSystemId, previous, expanded).filter { change ->
                if (subjectAddress == null) return@filter true
                if (editState(target.id, change.entityType, change.entityId)?.actionId != null) return@filter false
                val tokenId = (
                    (change.currentValue ?: change.previousValue)?.get("token_id")
                        as? JsonPrimitive
                    )?.content?.let(UUID::fromString)
                val types = compactReader(designSystemId, target).tokenTypes(listOfNotNull(tokenId))
                val presentation = valuePresentation(change, types)
                val paths = if (presentation == null) {
                    draftChangeDisplayPaths(change, types)
                } else {
                    presentation.fields?.map { it.id }
                }
                if (subjectAddress.path == null) paths == null else subjectAddress.path in paths.orEmpty()
            }
        }.read(actionId, snapshot, limit, cursor)
    }

    /** Только старые самостоятельные структуры требуют вычисляемой склейки без дозаполнения истории. */
    private suspend fun legacyRelatedSubject(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        actionId: String,
    ): JournalRelatedSubject? {
        val address = JournalSubjectAddress.parse(actionId) ?: return null
        if (address.path != null || address.entityType !in setOf("style", "variation")) return null
        return actions(projectId, systemAdmin, designSystemId, versionId)?.actions
            ?.firstOrNull { it.actionId == actionId }?.relatedSubject
    }

    override suspend fun actions(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): JournalActionSnapshot? = withJournalReadTimeout(journalReadTimeout) {
        val target = boundary(projectId, systemAdmin, designSystemId, versionId) ?: return null
        return actionSnapshot(designSystemId, versionId, target)
    }

    private fun actionSnapshot(
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        target: BoundaryRow,
        selectedTypes: Set<String>? = null,
    ): JournalActionSnapshot {
        val reader = compactReader(designSystemId, target)
        val collector = JournalActionCollector()
        val groupTimes = mutableMapOf<String, Instant>()
        var indexed = handlers.all { it.supportsAddressedRevert }
        reader.visitVisible(selectedTypes) { handler, batch ->
            val edits = editStates(target.id, batch.map { it.entityId }.distinct())
            val types = reader.tokenTypes(actionTokenIds(handler.entityType, batch).distinct())
            for (difference in batch) {
                val edit = edits[handler.entityType to difference.entityId]
                if (edit == null || edit.revision == 0L) indexed = false
                edit?.groupChangedAt?.let { groupTimes["g_${edit.actionId}"] = it }
                val change = change(handler, difference, designSystemId, target, edit)
                val presentation = if (edit?.actionId == null) valuePresentation(change, types) else null
                collector.add(change, edit?.actionId, types, presentation)
            }
        }
        val revision = if (versionId == null) resolvedDraftRevision(target.id) else null
        val result = actionsWithGroupTimes(collector.result(), groupTimes)
        return JournalActionSnapshot(
            "${target.id}/${revision ?: "published"}",
            result,
            indexed && result.none { it.relatedSubject != null },
        )
    }

    private fun actionTokenIds(entityType: String, batch: List<DraftSubjectChange>): List<UUID> = when (entityType) {
        "token" -> batch.map { it.entityId }
        "token-value" -> batch.mapNotNull {
            (it.currentValue ?: it.previousValue)?.get("token_id")
                ?.let { value -> (value as? JsonPrimitive)?.content }
                ?.let(UUID::fromString)
        }
        else -> emptyList()
    }

    override suspend fun actionSummary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): JournalActionPage? = withJournalReadTimeout(journalReadTimeout) {
        val target = boundary(projectId, systemAdmin, designSystemId, versionId) ?: return null
        return foldedSummary(designSystemId, versionId, target, null)
            ?: actionSnapshot(designSystemId, versionId, target).let {
                JournalActionPage(emptyList(), it.snapshot, null, it.actions.size, it.counts())
            }
    }

    private fun foldedSummary(
        owner: DesignSystemId,
        versionId: DesignSystemVersionId?,
        target: BoundaryRow,
        source: String?,
    ): JournalActionPage? {
        val projection = journalProjections.singleOrNull {
            it.entityType == "token-value" && it.supportsSummary(policies)
        } ?: return null
        val types = handlers.map { it.entityType }.toSet()
        if (!canFoldSummary(projection)) return null
        val other = actionSnapshot(owner, versionId, target, types - projection.entityType)
        return if (other.indexed) {
            val summary = FoldedJournalSummary(other, valuePresenters)
            val scope = JournalProjectionScope(
                owner.value,
                target.id,
                target.sequenceNumber,
                previousSequence(owner, target.sequenceNumber),
                null,
            )
            if (projection.visitSummary(scope, summary::add)) summary.page(source) else null
        } else {
            null
        }
    }

    private fun canFoldSummary(projection: JournalCandidateProjection): Boolean {
        val required = projection.requiredChangedTypes + projection.entityType
        return required.all { type ->
            val handler = handlers.singleOrNull { it.entityType == type } as? JournalProjectionHandler
            handler?.supportsValueSummary == true
        } && valuePresenters.all { it.supportsCompactSummary }
    }

    private fun actionsWithGroupTimes(
        actions: List<JournalAction>,
        groupTimes: Map<String, Instant>,
    ): List<JournalAction> = actions.map { action ->
        groupTimes[action.actionId]?.let { action.copy(changedAt = it) } ?: action
    }.sortedWith(compareByDescending<JournalAction> { it.changedAt }.thenByDescending { it.actionId })

    @Suppress("ReturnCount") // Отказы проверки адресов и черновика остаются явными защитными условиями.
    override suspend fun revertAddressed(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        targets: List<DraftAddressTarget>,
    ): DsResult<Unit> {
        val target = lockedBoundary(projectId, systemAdmin, designSystemId)
            ?: return DsResult.Failure(DsFailure.NotFound)
        if (target.id != draftId) return DsResult.Failure(DsFailure.Conflict("DRAFT_CHANGED"))
        val byType = handlers.associateBy { it.entityType }
        val subjects = targets.map { address ->
            val handler = byType[address.entityType]
                ?: return DsResult.Failure(DsFailure.InvalidRequest("invalid_entity_type"))
            if (!handler.supportsAddressedRevert) {
                return DsResult.Failure(DsFailure.InvalidRequest("invalid_entity_type"))
            }
            TrackedSubject(handler, address.entityId)
        }
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        if (hasGroupedSubject(target, designSystemId, previous, subjects)) {
            return DsResult.Failure(DsFailure.Conflict("GROUP_REVERT_REQUIRED"))
        }
        val batchParticipants = if (targets.all { it.entityType == "token-value" }) {
            literalValueBatchParticipants(listOfNotNull(byType["token-value"]) + policies + dependencies)
        } else {
            null
        }
        if (batchParticipants != null) {
            val request = DraftValueBatchRequest(
                designSystemId.value,
                draftId,
                projectId.value,
                systemAdmin,
                targets.map { it.entityId to it.expectedRevision },
            )
            revertValueBatch(request, batchParticipants)?.let { return it }
        }
        val checks = targets.map {
            DraftChangeRevertTarget(stableChangeId(draftId, it.entityType, it.entityId), it.expectedRevision)
        }
        val addressed = subjects.associateBy { stableChangeId(draftId, it.handler.entityType, it.entityId) }
        val result = verifySnapshot(target, designSystemId, previous, checks, addressed) ?: inBatchSavepoint {
            revertInOrder(projectId, systemAdmin, designSystemId, target, previous, subjects)
        }
        return when (result) {
            DraftChangeBatchRevertResult.Reverted -> DsResult.Success(Unit)
            is DraftChangeBatchRevertResult.Failed -> DsResult.Failure(result.result.toFailure(result.index))
        }
    }

    private suspend fun revertValueBatch(
        request: DraftValueBatchRequest,
        participants: List<LiteralValueBatchParticipant>,
    ): DsResult<Unit>? {
        for (batch in valueBatches) when (
            batch.revert(request) { context ->
                participants.all {
                    it.validLiteralBatch(context)
                }
            }
        ) {
            DraftValueBatchOutcome.REVERTED -> return DsResult.Success(Unit)
            DraftValueBatchOutcome.DEPENDENCY_CONFLICT ->
                return DsResult.Failure(DsFailure.Conflict("REVERT_DEPENDENCY_CONFLICT"))
            DraftValueBatchOutcome.NOT_APPLICABLE -> Unit
        }
        return null
    }

    @Suppress("ReturnCount") // Недоступный черновик и ошибка адресного чтения возвращаются до обогащения целей.
    override suspend fun tokenTargets(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        tenantId: UUID,
        tokenIds: Set<UUID>,
        cursor: String?,
    ): DsResult<DraftTokenTargetPage> = withJournalReadTimeout(journalReadTimeout) {
        val target = boundary(projectId, systemAdmin, designSystemId, null)
            ?: return DsResult.Failure(DsFailure.NotFound)
        if (target.id != draftId) return DsResult.Failure(DsFailure.Conflict("DRAFT_CHANGED"))
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        val byType = handlers.associateBy { it.entityType }
        val scope = TokenTargetScope(designSystemId.value, draftId, target.sequenceNumber, previous, tenantId, tokenIds)
        val result = AddressedTokenTargetReader(scope, byType) { addresses ->
            addressedChanges(target, designSystemId, previous, addresses)
        }.read(cursor)
        if (result !is DsResult.Success || result.value.targets.isEmpty()) return result
        return result.copy(value = TokenTargetGroupReader(scope).enrich(result.value))
    }

    private fun addressedChanges(
        target: BoundaryRow,
        designSystemId: DesignSystemId,
        previous: Long,
        addresses: List<Pair<String, UUID>>,
        createdTokenIds: Set<String> = emptySet(),
    ): List<DraftChange> {
        val byType = handlers.associateBy(DraftChangeHandler::entityType)
        val differences = addresses.groupBy({ it.first }, { it.second }).flatMap { (type, ids) ->
            byType[type]?.describeEntities(designSystemId.value, target.sequenceNumber, previous, ids.toSet()).orEmpty()
                .map { (type to it.entityId) to it }
        }.toMap()
        val known = addresses.associateWith { differences[it] }.toMutableMap()
        fun related(type: String, id: UUID): DraftSubjectChange? {
            val address = type to id
            if (address !in known) {
                known[address] = byType[type]?.describeEntity(designSystemId.value, target.sequenceNumber, previous, id)
            }
            return known[address]
        }
        val visible = addresses.mapNotNull { (type, id) ->
            val initial = related(type, id)?.let { DraftChangeCandidate(type, it) }
            val candidate = policies.fold(initial) { current, policy ->
                current?.let { policy.visibleEntity(target.id, it, ::related) }
            }
            (candidate ?: initial?.takeIf { it.isHiddenCreatedTokenValue(createdTokenIds) })
                ?.let { TypedDifference(byType.getValue(type), it.change) }
        }
        val edits = editStates(target.id, visible.map { it.difference.entityId }.distinct())
        return visible.map { (subject, difference) ->
            change(subject, difference, designSystemId, target, edits[subject.entityType to difference.entityId])
        }
    }

    override suspend fun summary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): Int? = withJournalReadTimeout(journalReadTimeout) {
        val target = boundary(projectId, systemAdmin, designSystemId, versionId) ?: return null
        return compactReader(designSystemId, target).summary { handler, difference ->
            change(handler, difference, designSystemId, target, null)
        }
    }

    override suspend fun changedTokenIds(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        tenantId: UUID,
    ): Set<UUID>? = withJournalReadTimeout(journalReadTimeout) {
        val target = boundary(projectId, systemAdmin, designSystemId, versionId) ?: return null
        return compactReader(designSystemId, target).tokenIds(tenantId)
    }

    private fun compactReader(owner: DesignSystemId, target: BoundaryRow) = CompactJournalReader(
        handlers,
        policies,
        owner,
        target.id,
        target.sequenceNumber,
        previousSequence(owner, target.sequenceNumber),
        journalProjections,
    )

    override suspend fun page(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        read: ModelReadQuery,
    ): ModelReadItems<DraftChange>? = list(projectId, systemAdmin, designSystemId, versionId)
        ?.modelReadJournalPage(read, DraftChange::entityType, DraftChange::entityId)

    override suspend fun list(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): List<DraftChange>? {
        val target = boundary(projectId, systemAdmin, designSystemId, versionId) ?: return null
        return changes(designSystemId, target)
    }

    private fun changes(designSystemId: DesignSystemId, target: BoundaryRow): List<DraftChange> {
        val previousSequence = previousSequence(designSystemId, target.sequenceNumber)
        val differences = boundedDifferences(target.id, designSystemId.value, target.sequenceNumber, previousSequence)
            ?: throw DraftChangeLimitExceededException()
        val edits = editStates(target.id, differences.map { it.difference.entityId }.distinct())
        val changes = differences.map { (subject, difference) ->
            change(subject, difference, designSystemId, target, edits[subject.entityType to difference.entityId])
        }.sortedWith(compareBy<DraftChange> { it.entityType }.thenBy { it.entityId.toString() })
        return changes
    }

    override suspend fun pageAndSummary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        read: ModelReadQuery,
    ): DraftJournalRead? = withJournalReadTimeout(journalReadTimeout) {
        val target = boundary(projectId, systemAdmin, designSystemId, versionId) ?: return null
        val changes = changes(designSystemId, target)
        return DraftJournalRead(
            changes.modelReadJournalPage(read, DraftChange::entityType, DraftChange::entityId),
            compactReader(designSystemId, target).count(changes),
        )
    }

    override suspend fun hasChanges(projectId: ProjectId, designSystemId: DesignSystemId): Boolean? {
        val target = boundary(projectId, false, designSystemId, null) ?: return null
        val previousSequence = previousSequence(designSystemId, target.sequenceNumber)
        return if (policies.all(DraftChangePolicy::preservesNonEmpty)) {
            hasAnyDraftChanges(handlers, designSystemId.value, target.sequenceNumber, previousSequence)
        } else {
            differences(target.id, designSystemId.value, target.sequenceNumber, previousSequence).isNotEmpty()
        }
    }

    @Suppress("ReturnCount") // Групповая цель отклоняется до проверки снимка и первой мутации.
    override suspend fun revertAll(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        changes: List<DraftChangeRevertTarget>,
    ): DraftChangeBatchRevertResult {
        val target = lockedBoundary(projectId, systemAdmin, designSystemId)
            ?: return DraftChangeBatchRevertResult.Failed(0, DraftChangeRevertResult.NotFound)
        val tracked = trackedSubjects(target.id, designSystemId.value, changes.mapTo(hashSetOf()) { it.changeId })
            ?: return DraftChangeBatchRevertResult.Failed(null, DraftChangeRevertResult.LimitExceeded)
        val previous = previousSequence(designSystemId, target.sequenceNumber)
        if (hasGroupedSubject(target, designSystemId, previous, tracked.values.toList())) {
            return DraftChangeBatchRevertResult.Failed(null, DraftChangeRevertResult.GroupRequired)
        }
        // Снимок клиента сверяется до первого отката: откат одной записи сам сдвигает редакции других.
        return verifySnapshot(target, designSystemId, previous, changes, tracked) ?: inBatchSavepoint {
            revertInOrder(
                projectId,
                systemAdmin,
                designSystemId,
                target,
                previous,
                changes.map { tracked.getValue(it.changeId) },
            )
        }
    }

    /** Отказ первой записи [changes], которой нет или редакция которой не совпала со снимком клиента. */
    private fun verifySnapshot(
        target: BoundaryRow,
        designSystemId: DesignSystemId,
        previous: Long,
        changes: List<DraftChangeRevertTarget>,
        tracked: Map<UUID, TrackedSubject>,
    ): DraftChangeBatchRevertResult.Failed? = changes.withIndex().firstNotNullOfOrNull { (index, change) ->
        val current = tracked[change.changeId]
            ?.let { currentChange(target, designSystemId, previous, it) }
            ?.editRevision
        when {
            current == null -> DraftChangeBatchRevertResult.Failed(index, DraftChangeRevertResult.NotFound)
            current != change.expectedRevision ->
                DraftChangeBatchRevertResult.Failed(index, DraftChangeRevertResult.Stale(current))
            else -> null
        }
    }

    /**
     * Выполняет пакет [block] в точке сохранения с открытым [DraftRevertBatch]; отказ или нарушение ограничений
     * базы откатывает пакет до точки сохранения.
     */
    private suspend fun inBatchSavepoint(
        block: suspend () -> DraftChangeBatchRevertResult,
    ): DraftChangeBatchRevertResult {
        val transaction = TransactionManager.current()
        transaction.exec("SAVEPOINT batch_revert")
        DraftRevertBatch.begin()
        val result = try {
            block()
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            if (listOf("23503", "23505", "23514").none(failure::hasSqlState)) {
                DraftRevertBatch.cancel()
                transaction.exec("ROLLBACK TO SAVEPOINT batch_revert")
                transaction.exec("RELEASE SAVEPOINT batch_revert")
                throw failure
            }
            DraftChangeBatchRevertResult.Failed(null, DraftChangeRevertResult.DependencyConflict)
        }
        if (result != DraftChangeBatchRevertResult.Reverted) {
            DraftRevertBatch.cancel()
            transaction.exec("ROLLBACK TO SAVEPOINT batch_revert")
        }
        transaction.exec("RELEASE SAVEPOINT batch_revert")
        return result
    }

    /**
     * Откатывает записи [subjects] по порядку под блокировкой, затем один раз выполняет отложенные действия
     * обработчиков, проверку зависимостей итогового состояния и ограничения базы.
     */
    @Suppress("ReturnCount") // Каждый отказ относится к своей записи пакета.
    private suspend fun revertInOrder(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        target: BoundaryRow,
        previous: Long,
        subjects: List<TrackedSubject>,
        createdTokenIds: Set<String> = emptySet(),
        paths: Map<Pair<String, UUID>, Set<String>> = emptyMap(),
    ): DraftChangeBatchRevertResult {
        val reverted = mutableListOf<Pair<Int, TrackedSubject>>()
        subjects.forEachIndexed { index, subject ->
            // Запись исчезла из-за предыдущих откатов пакета: её отличие уже снято.
            currentChange(target, designSystemId, previous, subject, createdTokenIds) ?: return@forEachIndexed
            if (!subject.handler.prepareRevert(designSystemId.value, subject.entityId) ||
                !lockDraftSubject(designSystemId.value, subject.handler.entityType, subject.entityId)
            ) {
                return DraftChangeBatchRevertResult.Failed(index, DraftChangeRevertResult.NotFound)
            }
            // Публикация между чтением границы и первой блокировкой меняет черновик: пакет к нему не относится.
            if (reverted.isEmpty() && boundary(projectId, systemAdmin, designSystemId, null)?.id != target.id) {
                return DraftChangeBatchRevertResult.Failed(index, DraftChangeRevertResult.NotFound)
            }
            val change = currentChange(
                target, designSystemId, previous, subject, createdTokenIds,
            ) ?: return@forEachIndexed
            val subjectPaths = paths[subject.handler.entityType to subject.entityId].orEmpty()
            val result = applyRevert(subject.handler, target.id, change, subjectPaths)
            if (result != DraftChangeRevertResult.Reverted) return DraftChangeBatchRevertResult.Failed(index, result)
            reverted += index to subject
        }
        DraftRevertBatch.complete()
        val entities = reverted.map { (_, subject) -> subject.handler.entityType to subject.entityId }
        dependencies.firstNotNullOfOrNull { it.firstInvalid(designSystemId.value, entities) }?.let { invalid ->
            return DraftChangeBatchRevertResult.Failed(
                reverted[invalid].first,
                DraftChangeRevertResult.DependencyConflict,
            )
        }
        checkDraftRevertConstraints()
        return DraftChangeBatchRevertResult.Reverted
    }

    /** Действующая запись журнала устойчивой сущности [subject] или `null`, если её отличия больше нет. */
    private fun currentChange(
        target: BoundaryRow,
        designSystemId: DesignSystemId,
        previous: Long,
        subject: TrackedSubject,
        createdTokenIds: Set<String> = emptySet(),
    ): DraftChange? = visibleEntity(
        target,
        designSystemId,
        subject,
        previous,
        createdTokenIds,
    )?.let { difference ->
        change(
            subject.handler,
            difference,
            designSystemId,
            target,
            editState(target.id, subject.handler.entityType, difference.entityId),
        )
    }

    override suspend fun revert(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        changeId: UUID,
        expectedRevision: Long,
        paths: Set<String>,
    ): DraftChangeRevertResult = checkedRevert {
        revertSubject(projectId, systemAdmin, designSystemId, changeId, expectedRevision, paths)
    }

    @Suppress("ReturnCount") // Прежние предметные отказы остаются явными защитными условиями.
    private suspend fun revertSubject(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        changeId: UUID,
        expectedRevision: Long,
        paths: Set<String>,
    ): DraftChangeRevertResult {
        val target = lockedBoundary(projectId, systemAdmin, designSystemId)
            ?: return DraftChangeRevertResult.NotFound
        val lookup = trackedSubject(target.id, designSystemId.value, changeId)
        if (lookup.exceeded) return DraftChangeRevertResult.LimitExceeded
        val tracked = lookup.subject ?: return DraftChangeRevertResult.NotFound
        if (!tracked.handler.prepareRevert(designSystemId.value, tracked.entityId) ||
            !lockDraftSubject(
                designSystemId.value,
                tracked.handler.entityType,
                tracked.entityId,
            )
        ) {
            return DraftChangeRevertResult.NotFound
        }
        val lockedTarget = boundary(projectId, systemAdmin, designSystemId, versionId = null)
            ?: return DraftChangeRevertResult.NotFound
        if (lockedTarget.id != target.id) return DraftChangeRevertResult.NotFound
        val subject = tracked.handler
        val difference = visibleEntity(lockedTarget, designSystemId, tracked)
            ?: return DraftChangeRevertResult.NotFound
        if (editState(lockedTarget.id, subject.entityType, difference.entityId)?.actionId != null) {
            return DraftChangeRevertResult.GroupRequired
        }
        val change = change(
            subject,
            difference,
            designSystemId,
            lockedTarget,
            editState(lockedTarget.id, subject.entityType, difference.entityId),
        )
        if (change.editRevision != expectedRevision) {
            return DraftChangeRevertResult.Stale(change.editRevision)
        }
        val result = applyRevert(subject, lockedTarget.id, change, paths)
        return if (result == DraftChangeRevertResult.Reverted &&
            dependencies.any { !it.valid(designSystemId.value, subject.entityType, change.entityId) }
        ) {
            DraftChangeRevertResult.DependencyConflict
        } else {
            result
        }
    }

    private fun visibleEntity(
        target: BoundaryRow,
        designSystemId: DesignSystemId,
        tracked: TrackedSubject,
        previous: Long = previousSequence(designSystemId, target.sequenceNumber),
        createdTokenIds: Set<String> = emptySet(),
    ): DraftSubjectChange? {
        fun related(type: String, id: UUID): DraftSubjectChange? = handlers.firstOrNull { it.entityType == type }
            ?.describeEntity(designSystemId.value, target.sequenceNumber, previous, id)
        val initial = related(tracked.handler.entityType, tracked.entityId)
            ?.let { DraftChangeCandidate(tracked.handler.entityType, it) } ?: return null
        var candidate = initial
        for (policy in policies) {
            candidate = policy.visibleEntity(target.id, candidate, ::related)
                ?: return initial.change.takeIf { initial.isHiddenCreatedTokenValue(createdTokenIds) }
        }
        return candidate.change
    }

    /** Скрытые значения удаляются явно только вместе с выбранным созданным определением токена. */
    private fun DraftChangeCandidate.isHiddenCreatedTokenValue(createdTokenIds: Set<String>): Boolean =
        entityType == "token-value" && change.previousValue == null &&
            (change.currentValue?.get("token_id") as? JsonPrimitive)?.content in createdTokenIds

    private fun trackedSubject(versionId: UUID, owner: UUID, changeId: UUID): SubjectLookup =
        trackedSubjects(versionId, owner, setOf(changeId))
            ?.let { SubjectLookup(it[changeId]) }
            ?: SubjectLookup(null, exceeded = true)

    /**
     * Устойчивые сущности записей [changeIds] одним проходом по техническим состояниям черновика; записи без
     * сущности в ответ не попадают. `null` — защитный предел журнала превышен раньше, чем найдены все записи.
     */
    private fun trackedSubjects(versionId: UUID, owner: UUID, changeIds: Set<UUID>): Map<UUID, TrackedSubject>? {
        val byType = handlers.associateBy(DraftChangeHandler::entityType)
        if (byType.isEmpty()) return emptyMap()
        val types = byType.keys.sorted()
        val sql = """
            SELECT entity_type, entity_id FROM entity_edit_states
            WHERE design_system_version_id = ? AND design_system_id = ? AND revision > 0
              AND entity_type IN (${types.joinToString(",") { "?" }})
            ORDER BY entity_type, entity_id LIMIT ${MAX_JOURNAL_CANDIDATES_PER_TYPE + 1}
        """.trimIndent()
        return TransactionManager.current().exec(
            sql,
            listOf(UUIDColumnType() to versionId, UUIDColumnType() to owner) + types.map { TextColumnType() to it },
        ) { rows ->
            var count = 0
            val found = hashMapOf<UUID, TrackedSubject>()
            while (found.size < changeIds.size && rows.next()) {
                if (++count > MAX_JOURNAL_CANDIDATES_PER_TYPE) return@exec null
                val type = rows.getString("entity_type")
                val entity = rows.getObject("entity_id", UUID::class.java)
                val changeId = stableChangeId(versionId, type, entity)
                if (changeId in changeIds) found[changeId] = TrackedSubject(requireNotNull(byType[type]), entity)
            }
            found
        }
    }

    private fun applyRevert(
        subject: DraftChangeHandler,
        versionId: UUID,
        change: DraftChange,
        paths: Set<String>,
    ): DraftChangeRevertResult =
        if (paths.isNotEmpty()) {
            revertFields(subject, versionId, change, paths)
        } else if (change.operation == ChangeOperation.CREATED) {
            revertCreated(subject, versionId, change.entityId)
        } else {
            if (subject.revert(versionId, change.entityId, removeStableEntity = false)) {
                discardRevertedEntityEditTracking(
                    versionId,
                    subject.entityType,
                    change.entityId,
                    removeState = false,
                )
                DraftChangeRevertResult.Reverted
            } else {
                DraftChangeRevertResult.NotFound
            }
        }

    private suspend fun checkedRevert(operation: suspend () -> DraftChangeRevertResult): DraftChangeRevertResult {
        val transaction = TransactionManager.current()
        transaction.exec("SAVEPOINT checked_revert")
        return try {
            val result = operation()
            if (result == DraftChangeRevertResult.Reverted) {
                checkDraftRevertConstraints()
            } else {
                transaction.exec("ROLLBACK TO SAVEPOINT checked_revert")
            }
            transaction.exec("RELEASE SAVEPOINT checked_revert")
            result
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            transaction.exec("ROLLBACK TO SAVEPOINT checked_revert")
            transaction.exec("RELEASE SAVEPOINT checked_revert")
            if (listOf("23503", "23505", "23514").any(failure::hasSqlState)) {
                DraftChangeRevertResult.DependencyConflict
            } else {
                throw failure
            }
        }
    }

    private fun revertFields(
        subject: DraftChangeHandler,
        versionId: UUID,
        change: DraftChange,
        paths: Set<String>,
    ): DraftChangeRevertResult {
        val previous = change.previousValue
        val current = change.currentValue
        if (change.operation != ChangeOperation.UPDATED || previous == null || current == null) {
            return DraftChangeRevertResult.InvalidPaths
        }
        return if (subject.revertFields(versionId, change.entityId, previous, current, paths)) {
            DraftChangeRevertResult.Reverted
        } else {
            DraftChangeRevertResult.InvalidPaths
        }
    }

    private fun revertCreated(subject: DraftChangeHandler, versionId: UUID, entityId: UUID): DraftChangeRevertResult {
        if (!subject.canRemoveCreated(versionId, entityId)) return DraftChangeRevertResult.DependencyConflict
        val transaction = TransactionManager.current()
        transaction.exec("SAVEPOINT revert_created_entity")
        return try {
            val removed = subject.revert(versionId, entityId, removeStableEntity = true)
            if (removed) {
                discardRevertedEntityEditTracking(versionId, subject.entityType, entityId, removeState = true)
            }
            if (!removed) transaction.exec("ROLLBACK TO SAVEPOINT revert_created_entity")
            transaction.exec("RELEASE SAVEPOINT revert_created_entity")
            if (removed) DraftChangeRevertResult.Reverted else DraftChangeRevertResult.NotFound
        } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
            transaction.exec("ROLLBACK TO SAVEPOINT revert_created_entity")
            transaction.exec("RELEASE SAVEPOINT revert_created_entity")
            if (failure.hasSqlState(FOREIGN_KEY_VIOLATION)) {
                DraftChangeRevertResult.DependencyConflict
            } else {
                throw failure
            }
        }
    }

    private fun change(
        subject: DraftChangeHandler,
        difference: DraftSubjectChange,
        designSystemId: DesignSystemId,
        target: BoundaryRow,
        edit: EditRow?,
    ): DraftChange {
        val previous = difference.previousValue
        val current = difference.currentValue
        val operation = when {
            previous == null && current != null -> ChangeOperation.CREATED
            previous != null && current == null -> ChangeOperation.DELETED
            else -> ChangeOperation.UPDATED
        }
        return DraftChange(
            changeId = stableChangeId(target.id, subject.entityType, difference.entityId),
            versionId = DesignSystemVersionId(target.id),
            designSystemId = designSystemId,
            entityType = subject.entityType,
            entityId = difference.entityId,
            operation = operation,
            changedPaths = difference.changedPaths,
            previousValue = previous,
            currentValue = current,
            actorId = edit?.actorId,
            changedAt = edit?.changedAt ?: target.createdAt,
            editRevision = difference.comparisonRevision ?: edit?.revision ?: 0,
        )
    }

    private fun lockedBoundary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
    ): BoundaryRow? {
        if (boundary(projectId, systemAdmin, designSystemId, null) == null) return null
        lockDesignSystemPublication(designSystemId.value)
        return boundary(projectId, systemAdmin, designSystemId, null)
    }

    private fun valuePresentation(
        change: DraftChange,
        types: Map<UUID, String?>,
    ): JournalValuePresentation? {
        if (change.entityType != "token-value" || change.operation != ChangeOperation.UPDATED) return null
        val tokenId = (
            (change.currentValue ?: change.previousValue)?.get("token_id")
                as? JsonPrimitive
            )?.content?.let(UUID::fromString)
        return valuePresenters.firstNotNullOfOrNull {
            it.present(types[tokenId], change.previousValue, change.currentValue)
        }
    }

    private fun hasGroupedSubject(
        target: BoundaryRow,
        designSystemId: DesignSystemId,
        previous: Long,
        subjects: List<TrackedSubject>,
    ): Boolean {
        if (subjects.isEmpty()) return false
        val jdbc = BatchJdbc()
        val grouped = jdbc.read(
            "SELECT entity_type, entity_id FROM entity_edit_states " +
                "WHERE design_system_version_id=? AND journal_action_id IS NOT NULL AND entity_id=ANY(?)",
            target.id,
            jdbc.uuids(subjects.map { it.entityId }),
        ) { it.getString(1) to it.getObject(2, UUID::class.java) }.toSet()
        return subjects.any {
            (it.handler.entityType to it.entityId) in grouped &&
                visibleEntity(target, designSystemId, it, previous) != null
        }
    }

    private fun differences(
        targetVersionId: UUID,
        designSystemId: UUID,
        sequenceNumber: Long,
        previousSequenceNumber: Long,
    ): List<TypedDifference> {
        val handlersByType = handlers.associateBy(DraftChangeHandler::entityType)
        val candidates = populatedDraftHandlers(handlers, designSystemId, sequenceNumber, previousSequenceNumber)
            .flatMap { subject ->
                subject.describe(designSystemId, sequenceNumber, previousSequenceNumber)
                    .map { difference -> DraftChangeCandidate(subject.entityType, difference) }
            }
        return policies.fold(candidates) { visible, policy -> policy.visible(targetVersionId, visible) }
            .mapNotNull { candidate ->
                handlersByType[candidate.entityType]?.let { TypedDifference(it, candidate.change) }
            }
    }

    private fun boundedDifferences(
        targetVersionId: UUID,
        designSystemId: UUID,
        sequenceNumber: Long,
        previousSequenceNumber: Long,
    ): List<TypedDifference>? {
        val handlersByType = handlers.associateBy(DraftChangeHandler::entityType)
        val candidates = populatedDraftHandlers(handlers, designSystemId, sequenceNumber, previousSequenceNumber)
            .flatMap { subject ->
                val described = subject.describe(
                    designSystemId,
                    sequenceNumber,
                    previousSequenceNumber,
                    limit = MAX_JOURNAL_CANDIDATES_PER_TYPE + 1,
                )
                if (described.size > MAX_JOURNAL_CANDIDATES_PER_TYPE) return null
                described.map { difference -> DraftChangeCandidate(subject.entityType, difference) }
            }
        val visible = policies.fold(candidates) { current, policy -> policy.visible(targetVersionId, current) }
        if (visible.size > MAX_JOURNAL_CHANGES) return null
        return visible.mapNotNull { candidate ->
            handlersByType[candidate.entityType]?.let { TypedDifference(it, candidate.change) }
        }
    }

    private fun stableChangeId(versionId: UUID, entityType: String, entityId: UUID): UUID = UUID.nameUUIDFromBytes(
        "$versionId:$entityType:$entityId".toByteArray(StandardCharsets.UTF_8),
    )

    private data class TypedDifference(val subject: DraftChangeHandler, val difference: DraftSubjectChange)
    private data class TrackedSubject(val handler: DraftChangeHandler, val entityId: UUID)
    private data class SubjectLookup(val subject: TrackedSubject?, val exceeded: Boolean = false)
}

internal fun hasAnyDraftChanges(
    handlers: List<DraftChangeHandler>,
    designSystemId: UUID,
    sequenceNumber: Long,
    previousSequenceNumber: Long,
): Boolean = handlers.any { handler ->
    handler.hasChanges(designSystemId, sequenceNumber, previousSequenceNumber)
}

private fun Throwable.hasSqlState(expected: String): Boolean = generateSequence(this) { it.cause }
    .filterIsInstance<SQLException>()
    .any { it.sqlState == expected }

private const val FOREIGN_KEY_VIOLATION = "23503"
private const val MAX_JOURNAL_CHANGES = 10_000
private const val MAX_JOURNAL_CANDIDATES_PER_TYPE = 100_000
