package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.MAX_IDEMPOTENCY_KEY_LENGTH
import com.dsbuilder.ds.core.application.RequestHash
import com.dsbuilder.ds.core.application.SeedPlatforms
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.valueOr

/** Ставит создание дизайн-системы в очередь. */
class StartCreationUseCase(
    private val tx: TransactionRunner,
    private val access: DsAccessPolicy,
    private val queue: CreationQueue,
    private val channel: String,
) {
    /** Сохраняет запрос и возвращает идентификатор попытки. */
    suspend fun execute(
        context: DsRequestContext,
        command: CreateDesignSystem,
        key: String?,
        oauthClient: String?,
        platforms: SeedPlatforms = SeedPlatforms(),
    ): DsResult<CreationOperation> {
        access.require(context, "design-systems:write").valueOr { return it }
        if (key.isNullOrBlank() || key.length > MAX_IDEMPOTENCY_KEY_LENGTH) {
            return DsResult.Failure(DsFailure.InvalidRequest("invalid_idempotency_key"))
        }
        val hash = RequestHash.canonical(command.requestBody(platforms))
        return tx.required(context) {
            val row = queue.enqueue(context, command, key, hash, channel, oauthClient, platforms)
            if (row.actor == context.actorId && row.hash == hash) {
                DsResult.Success(row)
            } else {
                DsResult.Failure(DsFailure.Conflict("IDEMPOTENCY_KEY_REUSED"))
            }
        }
    }
}
