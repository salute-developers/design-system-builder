package com.dsbuilder.ds.tokens.application

import com.dsbuilder.authorization.ProjectScope
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.application.readToken
import com.dsbuilder.ds.core.application.valueOr
import com.dsbuilder.ds.tokens.domain.Token
import java.util.UUID

/** Gets a token without revealing foreign project resources. */
class GetTokenUseCase(
    private val policy: DsAccessPolicy,
    private val transactions: TransactionRunner,
    private val repository: TokenRepository,
) {
    /** Performs the execute operation. */
    suspend fun execute(context: DsRequestContext, id: UUID): DsResult<Token> {
        policy.require(context, ProjectScope.TOKENS_READ).valueOr { return it }
        return transactions.readToken(context, id) { selected ->
            repository.findAccessible(selected.projectId, id)?.let { DsResult.Success(it) }
                ?: DsResult.Failure(DsFailure.NotFound)
        }
    }
}
