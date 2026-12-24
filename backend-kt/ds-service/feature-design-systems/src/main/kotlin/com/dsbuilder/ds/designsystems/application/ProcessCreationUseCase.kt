package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.ComposeSeedCatalog
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentReplayException
import com.dsbuilder.ds.core.application.IdempotentResponse
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.designsystems.domain.DesignSystem
import java.util.UUID

/** Выполняет один шаг подбора и сохраняет результат операции. */
class ProcessCreationUseCase(
    private val tx: TransactionRunner,
    private val access: DsAccessPolicy,
    private val queue: CreationQueue,
    private val catalog: ComposeSeedCatalog,
    private val create: CreateDesignSystemUseCase,
    private val roles: CreationProjectRole,
) {
    /** Обрабатывает одного кандидата очереди. */
    @Suppress("TooGenericExceptionCaught") // Неожиданная ошибка завершает операцию после отката.
    suspend fun execute(encode: (DesignSystem) -> String, error: (DsFailure) -> IdempotentResponse): Boolean {
        val owner = UUID.randomUUID()
        val row = tx.required { DsResult.Success(queue.claim(owner)) }.valueOr { return false } ?: return false
        val result = try {
            authorizedAttempt(row, owner, encode)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            org.slf4j.LoggerFactory.getLogger(javaClass).error("Creation operation ${row.id} failed", failure)
            DsResult.Failure(DsFailure.TechnicalFailure)
        }
        if (result is DsResult.Failure) saveFailure(row, owner, result.error, error)
        return true
    }

    private suspend fun authorizedAttempt(
        row: CreationOperation,
        owner: UUID,
        encode: (DesignSystem) -> String,
    ): DsResult<Unit> = when (val authorized = currentContext(row)) {
        is DsResult.Failure -> authorized
        is DsResult.Success -> process(row, owner, authorized.value.withIdempotentResponse(encode), encode)
    }

    private suspend fun process(
        row: CreationOperation,
        owner: UUID,
        context: DsRequestContext,
        encode: (DesignSystem) -> String,
    ): DsResult<Unit> {
        val candidates = selectCandidates(row, owner, context).valueOr { return it } ?: return DsResult.Success(Unit)
        return tx.required(context) {
            if (!queue.lock(row.id, owner)) return@required DsResult.Success(Unit)
            val created = try {
                catalog.withCreationSlot(wait = false) {
                    create.createInTransaction(
                        context,
                        row.command,
                        row.key,
                        composeReleaseId = candidates.first,
                        webSelection = WebSeedSelection(candidates.second, row.webChannel, row.platforms),
                        requestedRelease = null,
                        creationLease = owner,
                        channel = row.channel,
                    )
                } ?: run {
                    queue.defer(row.id, owner)
                    return@required DsResult.Success(Unit)
                }
            } catch (replay: IdempotentReplayException) {
                queue.finish(row.id, owner, replay.response.status, replay.response.body)
                return@required DsResult.Success(Unit)
            }
            val system = created.valueOr { return@required it }
            currentContext(row).valueOr { return@required it }
            queue.finish(row.id, owner, 201, encode(system))
            DsResult.Success(Unit)
        }
    }

    private suspend fun selectCandidates(
        row: CreationOperation,
        owner: UUID,
        context: DsRequestContext,
    ): DsResult<Pair<UUID?, UUID?>?> = tx.required(context) {
        if (!queue.lock(row.id, owner)) return@required DsResult.Success(null)
        val compose = if (!row.platforms.compose) {
            null
        } else {
            row.candidate ?: run {
                val page = catalog.page(row.after, row.channel).valueOr { return@required it }
                val id = page.releases.firstOrNull()?.id ?: return@required noCompatibleComposeCore(
                    row.channel, row.body.orEmpty(), mapOf("channel" to row.channel),
                )
                queue.selectCandidate(row.id, owner, id)
                id
            }
        }
        val web = if (!row.platforms.web) {
            null
        } else {
            row.webCandidate ?: run {
                val page = catalog.webPage(row.webAfter, row.webChannel).valueOr { return@required it }
                val id = page.releases.firstOrNull()?.id
                    ?: return@required noCompatibleWebCore(page.channel, row.body.orEmpty())
                queue.selectCandidate(row.id, owner, id, web = true)
                id
            }
        }
        DsResult.Success(compose to web)
    }

    private suspend fun saveFailure(
        row: CreationOperation,
        owner: UUID,
        failure: DsFailure,
        encode: (DsFailure) -> IdempotentResponse,
    ) {
        tx.required {
            when ((failure as? DsFailure.Unprocessable)?.code) {
                "COMPOSE_SEED_CORE_INCOMPATIBLE" -> queue.advance(row.id, owner, failure.message)
                "WEB_SEED_CORE_INCOMPATIBLE" -> queue.advance(row.id, owner, failure.message, web = true)
                else -> {
                    val response = encode(failure)
                    queue.finish(row.id, owner, response.status, response.body)
                }
            }
            DsResult.Success(Unit)
        }
    }

    private suspend fun currentContext(row: CreationOperation) =
        roles.currentContext(access, row.actor, row.project, row.admin, row.oauthClient, row.id.toString())
}
