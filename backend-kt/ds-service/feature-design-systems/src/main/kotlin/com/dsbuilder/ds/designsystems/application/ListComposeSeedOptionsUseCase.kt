package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.ComposeSeedCatalog
import com.dsbuilder.ds.core.application.ComposeSeedPage
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr
import java.util.UUID

/** Проверяет один релиз реальным созданием ДС в полностью откатываемой транзакции. */
class ListComposeSeedOptionsUseCase(
    private val access: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val catalog: ComposeSeedCatalog,
    private val probeRelease: suspend (DsRequestContext, UUID) -> DsResult<Boolean>,
) {
    /** Возвращает проверенные релизы и курсор продолжения поиска. */
    suspend fun execute(context: DsRequestContext, after: UUID?): DsResult<ComposeSeedPage> {
        access.require(context, "design-systems:write").valueOr { return it }
        val page = transactions.readOnly(context) { catalog.page(after) }.valueOr { return it }
        return checkedPage(context, page)
    }

    private suspend fun checkedPage(context: DsRequestContext, page: ComposeSeedPage): DsResult<ComposeSeedPage> {
        val compatible = page.releases.filter { probeRelease(context, it.id).valueOr { failure -> return failure } }
        return DsResult.Success(page.copy(releases = compatible))
    }
}
