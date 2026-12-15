package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.readVersionHistory
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.DesignSystemVersion

/** Lists versions below one accessible design system. */
class ListVersionsByDesignSystemUseCase(
    private val policy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val repository: DesignSystemVersionRepository,
) {
    /** Performs the execute operation. */
    suspend fun execute(context: DsRequestContext, id: DesignSystemId): DsResult<List<DesignSystemVersion>> {
        policy.require(context, "design-systems:read").valueOr { return it }
        return transactions.readVersionHistory(context, id.value) { selected ->
            repository.pageByDesignSystem(selected.projectId, id, selected.readQuery)
                ?.let { DsResult.Success(it.items, readPage = it.page) }
                ?: if (context.globalAdmin) {
                    DsResult.Success(emptyList())
                } else {
                    DsResult.Failure(DsFailure.NotFound)
                }
        }
    }
}
