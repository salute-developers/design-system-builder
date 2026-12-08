package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr
import java.util.UUID

/** Читает состояние создания для инициатора. */
class GetCreationStatusUseCase(
    private val tx: TransactionRunner,
    private val access: DsAccessPolicy,
    private val queue: CreationQueue,
) {
    /** Проверяет право создания и принадлежность операции. */
    suspend fun execute(context: DsRequestContext, id: UUID): DsResult<CreationOperation> {
        access.require(context, "design-systems:write").valueOr { return it }
        return tx.readOnly(context) {
            queue.find(id, context.projectId.value, context.actorId)
                ?.let { DsResult.Success(it) } ?: DsResult.Failure(DsFailure.NotFound)
        }
    }
}
