package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.presentation.coreReadContextJson
import com.dsbuilder.ds.core.presentation.dsPathDesignSystemId
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.designsystems.application.ListDraftChangesUseCase
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.designsystems.domain.JOURNAL_SOURCES
import com.dsbuilder.ds.designsystems.domain.JournalAction
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.UUID

internal fun Route.journalActionListRoute(evaluator: PolicyEvaluator, list: ListDraftChangesUseCase) {
    journalActionDetailRoute(evaluator, list)
    get(dsRoutePath("/api/design-systems/{designSystemId}/changes/actions")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        val owner = call.dsPathDesignSystemId()?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        val sources = call.request.queryParameters.getAll("source").orEmpty()
        if (sources.size > 1 || sources.any { it !in JOURNAL_SOURCES }) {
            return@get call.respondFailure(DsFailure.InvalidRequest("INVALID_QUERY"))
        }
        when (val result = list.actions(context, DesignSystemId(owner), sources.singleOrNull())) {
            is DsResult.Failure -> call.respondFailure(result.error)
            is DsResult.Success -> {
                val page = result.value
                call.respondSuccess(
                    result,
                    JournalActionPageResponse(
                        page.items.map(JournalActionResponse::from),
                        coreReadContextJson(requireNotNull(result.readContext)),
                        page.snapshot,
                        page.nextCursor,
                        page.total?.let {
                            JournalActionSummaryResponse(it, requireNotNull(page.sources), page.affectedSources)
                        },
                    ),
                )
            }
        }
    }
}

private fun Route.journalActionDetailRoute(evaluator: PolicyEvaluator, list: ListDraftChangesUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/changes/actions/{actionId}")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        val owner = call.dsPathDesignSystemId()?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        val id = call.parameters["actionId"] ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        val snapshot = call.request.queryParameters.getAll("snapshot")?.singleOrNull()
            ?: return@get call.respondFailure(DsFailure.InvalidRequest("INVALID_QUERY"))
        when (val result = list.actionDetails(context, DesignSystemId(owner), id, snapshot)) {
            is DsResult.Failure -> call.respondFailure(result.error)
            is DsResult.Success -> {
                val detail = result.value
                call.respondSuccess(
                    result,
                    JournalActionDetailResponse(
                        detail.actionId,
                        detail.items.map(DraftChangeResponse::from),
                        coreReadContextJson(requireNotNull(result.readContext)),
                        detail.snapshot,
                        detail.fingerprint,
                        detail.nextCursor,
                    ),
                )
            }
        }
    }
}

@Serializable
internal data class JournalActionDetailResponse(
    val actionId: String,
    val items: List<DraftChangeResponse>,
    val context: JsonObject,
    val snapshot: String,
    val fingerprint: String?,
    val nextCursor: String?,
)

@Serializable
internal data class JournalActionPageResponse(
    val items: List<JournalActionResponse>,
    val context: JsonObject,
    val snapshot: String,
    val nextCursor: String?,
    val summary: JournalActionSummaryResponse?,
)

@Serializable
internal data class JournalActionSummaryResponse(
    val total: Int,
    val sources: Map<String, Int>,
    val affectedSources: Set<String>? = null,
)

@Serializable
internal data class JournalActionResponse(
    val actionId: String,
    val grouped: Boolean,
    val entityType: String,
    val entityId: String,
    val path: String?,
    val sources: Set<String>,
    val actorId: String?,
    val changedAt: String,
    val operation: String,
    val subject: JsonObject,
    val preview: JournalPreviewResponse?,
    val revertPaths: Set<String>?,
    val parameterLabel: String?,
    val relatedSubject: JournalRelatedSubjectResponse?,
    val origins: List<JournalMutationOriginResponse> = emptyList(),
) {
    companion object {
        fun from(action: JournalAction) = JournalActionResponse(
            action.actionId.toString(), action.grouped, action.entityType, action.entityId.toString(),
            action.path, action.sources, action.actorId, action.changedAt.toString(),
            action.operation.name.lowercase(), action.subject,
            action.preview?.let { JournalPreviewResponse(it.path, it.before, it.after, it.label) },
            action.revertPaths, action.parameterLabel,
            action.relatedSubject?.let {
                JournalRelatedSubjectResponse(it.entityType, it.entityId.toString(), it.subject)
            },
            action.origins.map {
                JournalMutationOriginResponse(it.tokenId.toString(), it.tenantId.toString(), it.platform, it.mode)
            },
        )
    }
}

@Serializable
internal data class JournalRelatedSubjectResponse(val entityType: String, val entityId: String, val subject: JsonObject)

@Serializable
internal data class JournalPreviewResponse(
    val path: String,
    val before: JsonElement?,
    val after: JsonElement?,
    val label: String?,
)

@Serializable
internal data class JournalMutationOriginResponse(
    val tokenId: String,
    val tenantId: String,
    val platform: String,
    val mode: String,
)
