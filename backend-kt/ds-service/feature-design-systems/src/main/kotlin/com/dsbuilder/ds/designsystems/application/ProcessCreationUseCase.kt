package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.authorization.ProjectActorType
import com.dsbuilder.authorization.ProjectPrincipal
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
    suspend fun execute(encode: (DesignSystem) -> String, error: (DsFailure) -> IdempotentResponse): Boolean {
        val owner = UUID.randomUUID()
        val row = tx.required { DsResult.Success(queue.claim(owner)) }.valueOr { return false } ?: return false
        val result = when (val authorized = currentContext(row)) {
            is DsResult.Failure -> authorized
            is DsResult.Success -> process(row, owner, authorized.value.withIdempotentResponse(encode), encode)
        }
        if (result is DsResult.Failure) saveFailure(row, owner, result.error, error)
        return true
    }

    private suspend fun process(
        row: CreationOperation,
        owner: UUID,
        context: DsRequestContext,
        encode: (DesignSystem) -> String,
    ): DsResult<Unit> {
        val candidate = tx.required(context) {
            row.candidate?.let { return@required DsResult.Success(it) }
            if (!queue.lock(row.id, owner)) return@required DsResult.Success(null)
            val page = catalog.page(row.after, row.channel).valueOr { return@required it }
            val release = page.releases.firstOrNull() ?: return@required noCompatibleComposeCore(
                row.channel, row.body.orEmpty(), mapOf("channel" to row.channel),
            )
            queue.selectCandidate(row.id, owner, release.id)
            DsResult.Success(release.id)
        }.valueOr { return it } ?: return DsResult.Success(Unit)
        return tx.required(context) {
            if (!queue.lock(row.id, owner)) return@required DsResult.Success(Unit)
            val created = try {
                create.createInTransaction(
                    context,
                    row.command,
                    row.key,
                    composeReleaseId = candidate,
                    requestedRelease = null,
                    creationLease = owner,
                    channel = row.channel,
                )
            } catch (replay: IdempotentReplayException) {
                queue.finish(row.id, owner, replay.response.status, replay.response.body)
                return@required DsResult.Success(Unit)
            }
            if (created is DsResult.Failure) {
                val failure = created.error
                if (failure is DsFailure.Unprocessable && failure.code == "COMPOSE_SEED_CORE_INCOMPATIBLE") {
                    val fields = failure.fields + ("candidate" to candidate.toString())
                    return@required DsResult.Failure(failure.copy(fields = fields))
                }
                return@required created
            }
            currentContext(row).valueOr { return@required it }
            queue.finish(row.id, owner, 201, encode((created as DsResult.Success).value))
            DsResult.Success(Unit)
        }
    }

    private suspend fun saveFailure(
        row: CreationOperation,
        owner: UUID,
        failure: DsFailure,
        encode: (DsFailure) -> IdempotentResponse,
    ) {
        tx.required {
            val candidate = (failure as? DsFailure.Unprocessable)?.fields?.get("candidate")
            if (candidate == null) {
                val response = encode(failure)
                queue.finish(row.id, owner, response.status, response.body)
            } else {
                queue.advance(row.id, owner, UUID.fromString(candidate), failure.message)
            }
            DsResult.Success(Unit)
        }
    }

    @Suppress("TooGenericExceptionCaught") // Ошибка провайдера доступа отличается от отзыва роли.
    private suspend fun currentContext(row: CreationOperation): DsResult<DsRequestContext> {
        val role = try {
            roles.resolve(row.actor, row.project, row.admin, row.oauthClient)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return DsResult.Failure(DsFailure.DependencyUnavailable("project-access"))
        }
        val principal = ProjectPrincipal(ProjectActorType.USER, row.actor, row.project, role)
        val context = DsRequestContext(principal, row.id.toString())
        access.require(context, "design-systems:write").valueOr { return it }
        return DsResult.Success(context)
    }
}
