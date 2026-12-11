package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.core.presentation.OkResponse
import com.dsbuilder.ds.core.presentation.dsPathDesignSystemId
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.designsystems.application.RevertDraftChangesUseCase
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import io.ktor.server.request.receiveText
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

internal fun Route.journalRevertRoutes(evaluator: PolicyEvaluator, revert: RevertDraftChangesUseCase, json: Json) {
    val strict = Json(json) { ignoreUnknownKeys = false }
    post(dsRoutePath("/api/design-systems/{designSystemId}/changes/actions/{actionId}/revert")) {
        val context = call.modelRequestContext(evaluator) ?: return@post
        val owner = call.dsPathDesignSystemId()?.uuid()
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        val rawId = call.parameters["actionId"].orEmpty()
        val group = rawId.removePrefix("g_").uuid()?.takeIf { rawId == "g_$it" }
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_action_id"))
        val body = call.receiveText()
        val request = runCatching {
            require(body.length <= 2048)
            strict.decodeFromString<RevertJournalActionRequest>(body)
        }.getOrNull() ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
        val draft = request.draftId.uuid()
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_draft_id"))
        val key = call.dsTrustedHeaders()["Idempotency-Key"].orEmpty()
        when (
            val result = revert.executeAction(
                context.withIdempotentResponse { _: Unit -> json.encodeToString(OkResponse()) },
                DesignSystemId(owner),
                draft,
                group,
                request.fingerprint,
                key,
            )
        ) {
            is DsResult.Success -> call.respondSuccess(result, OkResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
    post(dsRoutePath("/api/design-systems/{designSystemId}/changes/revert-draft")) {
        val context = call.modelRequestContext(evaluator) ?: return@post
        val owner = call.dsPathDesignSystemId()?.uuid()
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        val body = call.receiveText()
        val request = runCatching {
            require(body.length <= 2048)
            strict.decodeFromString<RevertJournalDraftRequest>(body)
        }.getOrNull() ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
        val draft = request.draftId.uuid()
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_draft_id"))
        val key = call.dsTrustedHeaders()["Idempotency-Key"].orEmpty()
        when (
            val result = revert.executeDraft(
                context.withIdempotentResponse { _: Unit -> json.encodeToString(OkResponse()) },
                DesignSystemId(owner),
                draft,
                request.draftRevision,
                key,
                request.source,
            )
        ) {
            is DsResult.Success -> call.respondSuccess(result, OkResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

@Serializable
internal data class RevertJournalActionRequest(val draftId: String, val fingerprint: String)

@Serializable
internal data class RevertJournalDraftRequest(
    val draftId: String,
    val draftRevision: Long,
    val source: String? = null,
)

private fun String.uuid(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()
