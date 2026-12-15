package com.dsbuilder.ds.components.application

import com.dsbuilder.ds.components.domain.EditorPropertyValue
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import java.util.UUID

/** Задаёт порядок значений состояний свойства оформления в области. */
class ReorderAppearanceStatesUseCase(
    private val policy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val repository: AppearanceEditorRepository,
) {
    /** Выполняет сценарий. */
    suspend fun execute(
        context: DsRequestContext,
        appearanceId: UUID,
        command: AppearanceEditorRepository.StateOrder,
    ): DsResult<List<EditorPropertyValue>> = modelMutate(policy, transactions, context.copy(journalBatch = true)) {
        repository.reorderStates(context.projectId, context.globalAdmin, appearanceId, command)
    }
}
