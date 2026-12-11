package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.designsystems.domain.DesignSystem

/** Lists design systems accessible to the trusted project. */
class ListDesignSystemsUseCase(
    private val accessPolicy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val repository: DesignSystemRepository,
) {
    /** Performs the execute operation. */
    suspend fun execute(context: DsRequestContext): DsResult<List<DesignSystem>> {
        accessPolicy.require(context, "design-systems:read").valueOr { return it }
        return transactions.readOnly(context) {
            DsResult.Success(repository.listAccessible(context.projectId))
        }
    }
}
