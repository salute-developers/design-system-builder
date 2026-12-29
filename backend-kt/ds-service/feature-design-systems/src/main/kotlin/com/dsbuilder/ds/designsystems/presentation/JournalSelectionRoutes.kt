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
import com.dsbuilder.ds.designsystems.application.JournalRevertSelection
import com.dsbuilder.ds.designsystems.application.JournalRevertSelectionPlan
import com.dsbuilder.ds.designsystems.application.RevertDraftChangesUseCase
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveChannel
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

/** Предварительный расчёт и отмена выбранных действий журнала активного черновика. */
internal fun Route.journalSelectionRoutes(
    evaluator: PolicyEvaluator,
    revert: RevertDraftChangesUseCase,
    json: Json,
) {
    val strict = Json(json) { ignoreUnknownKeys = false }
    post(dsRoutePath("/api/design-systems/{designSystemId}/changes/revert-selection/preview")) {
        val context = call.modelRequestContext(evaluator) ?: return@post
        val request = call.selectionRequest(strict) ?: return@post
        val result = revert.planSelection(
            context,
            DesignSystemId(request.owner),
            request.draftId,
            request.body.draftRevision,
            request.selection,
        )
        call.respondResult(result) { JournalRevertPlanResponse.from(it) }
    }
    post(dsRoutePath("/api/design-systems/{designSystemId}/changes/revert-selection")) {
        val context = call.modelRequestContext(evaluator) ?: return@post
        val request = call.selectionRequest(strict) ?: return@post
        val key = call.dsTrustedHeaders()["Idempotency-Key"].orEmpty()
        val result = revert.executeSelection(
            context.withIdempotentResponse { _: Unit -> json.encodeToString(OkResponse()) },
            DesignSystemId(request.owner),
            request.draftId,
            request.body.draftRevision,
            request.selection,
            request.body.fingerprint,
            key,
        )
        call.respondResult(result) { OkResponse() }
    }
}

private suspend inline fun <T, reified R : Any> ApplicationCall.respondResult(
    result: DsResult<T>,
    body: (T) -> R,
) = when (result) {
    is DsResult.Success -> respondSuccess(result, body(result.value))
    is DsResult.Failure -> respondFailure(result.error)
}

private class SelectionRequest(
    val owner: UUID,
    val draftId: UUID,
    val body: RevertJournalSelectionRequest,
    val selection: JournalRevertSelection,
)

/** Разбирает тело не больше [SELECTION_BODY_LIMIT] байт; при ошибке сам отвечает клиенту и возвращает `null`. */
@Suppress("ReturnCount") // Каждый отказ разбора отвечает своим кодом до вызова сценария.
private suspend fun ApplicationCall.selectionRequest(strict: Json): SelectionRequest? {
    val owner = dsPathDesignSystemId()?.uuid()
        ?: return null.also { respondFailure(DsFailure.InvalidRequest("invalid_id")) }
    val bytes = receiveChannel().readRemaining(SELECTION_BODY_LIMIT + 1L).readByteArray()
    val body = bytes.takeIf { it.size <= SELECTION_BODY_LIMIT }?.let { raw ->
        runCatching { strict.decodeFromString<RevertJournalSelectionRequest>(raw.decodeToString()) }.getOrNull()
    } ?: return null.also { respondFailure(DsFailure.InvalidRequest("invalid_body")) }
    val draftId = body.draftId.uuid()
        ?: return null.also { respondFailure(DsFailure.InvalidRequest("invalid_draft_id")) }
    val selection = body.selection.toSelection()
        ?: return null.also { respondFailure(DsFailure.InvalidRequest("invalid_revert_selection")) }
    return SelectionRequest(owner, draftId, body, selection)
}

/** Тело расчёта и команды отмены выбора; без `fingerprint` из расчёта команда получает `REVERT_SELECTION_STALE`. */
@Serializable
internal data class RevertJournalSelectionRequest(
    val draftId: String,
    val draftRevision: Long,
    val selection: JournalRevertSelectionRequest,
    val fingerprint: String = "",
)

/** Выбор `ids` с явными действиями либо `filter` по разделу с исключениями; поля другого режима не учитываются. */
@Serializable
internal data class JournalRevertSelectionRequest(
    val mode: String,
    val actionIds: List<String>? = null,
    val source: String? = null,
    val excludedActionIds: List<String>? = null,
) {
    fun toSelection(): JournalRevertSelection? = when (mode) {
        "ids" -> actionIds?.let(JournalRevertSelection::Ids)
        "filter" -> JournalRevertSelection.Filter(source, excludedActionIds.orEmpty())
        else -> null
    }
}

/** Расчёт состава отмены выбора. */
@Serializable
internal data class JournalRevertPlanResponse(
    val draftRevision: Long,
    val fingerprint: String,
    val selectedCount: Int,
    val related: List<JournalActionResponse>,
    val affectedSources: Set<String>,
    val blockedReason: String?,
) {
    companion object {
        fun from(plan: JournalRevertSelectionPlan) = JournalRevertPlanResponse(
            plan.draftRevision,
            plan.fingerprint,
            plan.selectedCount,
            plan.related.map(JournalActionResponse::from),
            plan.affectedSources,
            plan.blockedReason,
        )
    }
}

private fun String.uuid(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()

private const val SELECTION_BODY_LIMIT = 2 * 1024 * 1024
