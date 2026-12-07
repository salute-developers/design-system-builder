package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.ComposeSeedCatalog
import com.dsbuilder.ds.core.application.ComposeSeedPage
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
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
    private val create: CreateDesignSystemUseCase,
) {
    /** Возвращает проверенные релизы и курсор продолжения поиска. */
    suspend fun execute(context: DsRequestContext, after: UUID?): DsResult<ComposeSeedPage> {
        access.require(context, "design-systems:write").valueOr { return it }
        val page = transactions.readOnly(context) { catalog.page(after) }.valueOr { return it }
        return checkPage(context, page)
    }

    private suspend fun checkPage(context: DsRequestContext, page: ComposeSeedPage): DsResult<ComposeSeedPage> {
        val compatible = page.releases.filter { release ->
            transactions.rollback(context) {
                if (!catalog.tryStartProbe()) {
                    return@rollback DsResult.Failure(
                        DsFailure.Conflict(
                            "COMPOSE_SEED_PROBE_BUSY",
                            message = "Проверка занята. Повторите запрос этой версии позже.",
                        ),
                    )
                }
                try {
                    val probe = CreateDesignSystem("compose-probe-${UUID.randomUUID()}", "compose-probe", null)
                    create.initialize(context, probe, release.id)
                    DsResult.Success(true)
                } catch (error: DesignSystemInitializationException) {
                    val failure = error.failure
                    if (failure is DsFailure.Unprocessable && failure.code == "COMPOSE_SEED_CORE_INCOMPATIBLE") {
                        DsResult.Success(false)
                    } else {
                        DsResult.Failure(failure)
                    }
                }
            }.valueOr { return it }
        }
        return DsResult.Success(page.copy(releases = compatible))
    }
}
