package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.designsystems.domain.DesignDocument
import com.dsbuilder.ds.designsystems.domain.DesignDocumentContent

/** Сохраняет снимок исходника с обязательными правами чтения и записи до проверки повторов. */
class SaveDesignDocumentUseCase(
    private val repository: DesignDocumentRepository,
    private val access: DsAccessPolicy,
    private val transactions: TransactionRunner,
) {
    /** Нормализует переводы строк и передаёт условную запись в одну транзакцию. */
    suspend fun execute(context: DsRequestContext, command: SaveDesignDocument): DsResult<DesignDocument> {
        documentMutationFailure(context, access)?.let { return DsResult.Failure(it) }
        if (!DesignDocumentContent.fits(command.content)) {
            return DsResult.Failure(DsFailure.Unprocessable("DOCUMENT_TOO_LARGE", "Документ превышает 256 КиБ UTF-8"))
        }
        return transactions.required(context.copy(version = null)) {
            repository.save(context, command.copy(content = DesignDocumentContent.normalize(command.content)))
        }
    }
}

internal fun documentWriteFailure(context: DsRequestContext, access: DsAccessPolicy): DsFailure? {
    if (context.publicRead != null) return DsFailure.Forbidden
    for (permission in listOf("design-systems:read", "design-systems:write")) {
        val result = access.require(context, permission)
        if (result is DsResult.Failure) return result.error
    }
    return null
}

internal fun documentMutationFailure(context: DsRequestContext, access: DsAccessPolicy): DsFailure? {
    val authorization = documentWriteFailure(context, access)
    val key = context.mutationRequest?.key
    return when {
        authorization != null -> authorization
        context.versionId != null || context.version !in setOf(null, "draft") ->
            DsFailure.Conflict("READ_ONLY_VERSION")
        key.isNullOrBlank() || key.length > com.dsbuilder.ds.core.application.MAX_IDEMPOTENCY_KEY_LENGTH ->
            DsFailure.InvalidRequest("invalid_idempotency_key")
        else -> null
    }
}
