package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadItems
import com.dsbuilder.ds.core.application.ModelReadQuery
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersionId
import com.dsbuilder.ds.designsystems.domain.DraftChange
import com.dsbuilder.ds.designsystems.domain.DraftChangeRevertResult
import com.dsbuilder.ds.designsystems.domain.JournalPreview
import java.util.UUID
/** Читает вычисляемые изменения и откатывает редакции активного черновика. */
interface DraftChangeRepository {
    /** Читает страницу действий, включая адресное продолжение после курсора. */
    suspend fun actionPage(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        read: ModelReadQuery,
        source: String?,
    ): DsResult<JournalActionPage> =
        actions(projectId, systemAdmin, designSystemId, versionId)?.page(read, source)
            ?: DsResult.Failure(DsFailure.NotFound)

    /** Читает точную сводку без построения строк списка на весь журнал. */
    suspend fun actionSummary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): JournalActionPage? = actions(projectId, systemAdmin, designSystemId, versionId)?.let {
        JournalActionPage(emptyList(), it.snapshot, null, it.actions.size, it.counts())
    }

    /** Читает короткие сравнения только выбранной страницы самостоятельных действий. */
    suspend fun actionPreviews(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        actionIds: List<String>,
    ): Map<String, JournalPreview> = emptyMap()

    /** Отменяет подтверждённый актуальный состав атомарного пакета. */
    suspend fun revertAction(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        actionId: UUID,
        fingerprint: String,
    ): DsResult<Unit> = error("Journal action revert is not implemented")

    /** Сбрасывает предметные отличия всей подтверждённой редакции черновика. */
    suspend fun revertDraft(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
    ): DsResult<Unit> = error("Draft reset is not implemented")

    /** Отменяет все действия раздела и полный состав их пакетов на подтверждённой редакции черновика. */
    suspend fun revertSource(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
        source: String,
    ): DsResult<Unit> = error("Journal source revert is not implemented")

    /** Рассчитывает состав отмены выбора на подтверждённой редакции черновика без изменения данных. */
    suspend fun planSelection(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
        selection: JournalRevertSelection,
    ): DsResult<JournalRevertSelectionPlan> = error("Journal selection plan is not implemented")

    /** Атомарно отменяет выбор вместе со связанными действиями, если состав совпал с отпечатком расчёта. */
    suspend fun revertSelection(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        revision: Long,
        selection: JournalRevertSelection,
        fingerprint: String,
    ): DsResult<Unit> = error("Journal selection revert is not implemented")

    /** Читает участников одного действия по индексу предметных адресов. */
    suspend fun actionDetails(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        actionId: String,
        snapshot: String,
        limit: Int,
        cursor: String?,
    ): DsResult<JournalActionDetails> = error(
        "Journal action details are not implemented",
    )

    /** Собирает компактные действия выбранной версии без предела прежней полной выдачи. */
    suspend fun actions(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): JournalActionSnapshot? = error("Journal actions are not implemented")

    /** Отменяет переданные адреса без разрешения changeId через общий журнал. */
    suspend fun revertAddressed(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        targets: List<DraftAddressTarget>,
    ): DsResult<Unit>

    /** Читает цели только выбранных токенов и их значений одной темы. */
    suspend fun tokenTargets(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        draftId: UUID,
        tenantId: UUID,
        tokenIds: Set<UUID>,
        cursor: String?,
    ): DsResult<DraftTokenTargetPage>

    /** Вычисляет журнал активного черновика или указанной публикации. */
    suspend fun list(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): List<DraftChange>?

    /** Считает отображаемые строки порциями, независимо от предела полного журнала. */
    suspend fun summary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
    ): Int?

    /** Возвращает только уникальные ID видимо изменённых токенов выбранной темы. */
    suspend fun changedTokenIds(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        tenantId: UUID,
    ): Set<UUID>?

    /** Сохраняет предел вычисления журнала до применения страницы. */
    suspend fun page(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        read: ModelReadQuery,
    ): ModelReadItems<DraftChange>? = list(projectId, systemAdmin, designSystemId, versionId)
        ?.let { ModelReadItems(it) }

    /** Журнал вместе с точным числом отображаемых строк той же границы чтения. */
    suspend fun pageAndSummary(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        versionId: DesignSystemVersionId?,
        read: ModelReadQuery,
    ): DraftJournalRead? =
        page(projectId, systemAdmin, designSystemId, versionId, read)?.let {
            DraftJournalRead(it, null)
        }

    /** Проверяет, содержит ли выбранный активный черновик хотя бы одно предметное изменение. */
    suspend fun hasChanges(projectId: ProjectId, designSystemId: DesignSystemId): Boolean?

    /**
     * Откатывает записи [changes] активного черновика одним пакетом в присланном порядке (от новой к старой).
     * Сначала все записи сверяются с редакциями снимка журнала клиента — до первого отката; затем записи
     * откатываются по редакции на своём шаге, а запись, исчезнувшая из-за предыдущих откатов пакета, считается
     * отменённой. Предметные действия после отката, проверка зависимостей и ограничений выполняются один раз для
     * итогового состояния. При отказе вызывающий откатывает транзакцию.
     */
    suspend fun revertAll(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        changes: List<DraftChangeRevertTarget>,
    ): DraftChangeBatchRevertResult = error("Batch draft change revert is not implemented")

    /** Откатывает актуальную черновую редакцию одной устойчивой сущности. */
    suspend fun revert(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: DesignSystemId,
        changeId: UUID,
        expectedRevision: Long,
        paths: Set<String> = emptySet(),
    ): DraftChangeRevertResult
}
