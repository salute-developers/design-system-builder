package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.IdempotentReplayException
import com.dsbuilder.ds.core.application.IdempotentRequestLookup
import com.dsbuilder.ds.core.application.IdempotentRequestRepository
import com.dsbuilder.ds.core.application.IdempotentResponse
import com.dsbuilder.ds.core.application.RequestHash
import com.dsbuilder.ds.core.application.TransactionRunner

/** Создаёт документ без перезаписи, сохраняя различающиеся статусы первого создания и повторного чтения. */
class CreateDesignDocumentUseCase(
    private val repository: DesignDocumentRepository,
    private val access: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val requests: IdempotentRequestRepository,
) {
    /** Проверяет оба права до выдачи сохранённого ответа, даже если исходный черновик уже опубликован. */
    suspend fun execute(context: DsRequestContext, command: CreateDesignDocument): DsResult<DesignDocumentCreation> {
        documentMutationFailure(context, access)?.let { return DsResult.Failure(it) }
        val request = requireNotNull(context.mutationRequest)
        // Общий TransactionRunner сохраняет фиксированный статус команды. У создания документа
        // первый ответ может быть 201 либо 200, поэтому результат записывается здесь в той же транзакции.
        return transactions.required(context.copy(mutationRequest = null, version = null)) {
            val hash = RequestHash.canonical(request.body)
            when (val lookup = requests.lookup(context.projectId, request.key, request.operation, hash)) {
                IdempotentRequestLookup.PayloadMismatch ->
                    DsResult.Failure(DsFailure.Conflict("IDEMPOTENCY_KEY_REUSED"))
                is IdempotentRequestLookup.Replayed -> throw IdempotentReplayException(lookup.response)
                IdempotentRequestLookup.New -> {
                    val result = repository.createFromTemplate(context, command)
                    if (result is DsResult.Success) {
                        val encode = requireNotNull(context.idempotentResponseEncoder)
                        requests.save(
                            context.projectId,
                            request.key,
                            context.actorId,
                            request.operation,
                            hash,
                            IdempotentResponse(if (result.value.created) 201 else 200, encode(result.value)),
                        )
                    }
                    result
                }
            }
        }
    }
}
