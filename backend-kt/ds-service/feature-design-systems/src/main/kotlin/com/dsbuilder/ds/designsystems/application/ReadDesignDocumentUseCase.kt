package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ModelReadTarget
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.designsystems.domain.DesignDocument
import java.util.UUID

/** Читает документ только в проектном контексте с разрешённой временной границей. */
class ReadDesignDocumentUseCase(
    private val repository: DesignDocumentRepository,
    private val access: DsAccessPolicy,
    private val transactions: TransactionRunner,
) {
    /** Разрешает выбранную версию до обращения к предметному хранилищу. */
    suspend fun execute(context: DsRequestContext, designSystemId: UUID): DsResult<DesignDocument?> {
        if (context.publicRead != null) return DsResult.Failure(DsFailure.Forbidden)
        access.require(context, "design-systems:read").valueOr { return it }
        return transactions.readOnly(context, ModelReadTarget(ModelReadTarget.Kind.DESIGN_SYSTEM, designSystemId)) {
                selected ->
            DsResult.Success(repository.read(selected, designSystemId))
        }
    }
}
