package com.dsbuilder.ds.components.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.components.application.GetStateSetUseCase
import com.dsbuilder.ds.components.application.ListStateSetsUseCase
import com.dsbuilder.ds.components.application.ResolveStateSetUseCase
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.core.presentation.TrustedDsRequestContextMapper
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json

/** Registers canonical state-set routes. */
@Suppress("CyclomaticComplexMethod", "LongMethod")
fun Route.stateSetRoutes(
    evaluator: PolicyEvaluator,
    list: ListStateSetsUseCase,
    get: GetStateSetUseCase,
    resolve: ResolveStateSetUseCase,
    json: Json,
) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/state-sets")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        when (val result = list.execute(context)) {
            is DsResult.Success -> call.respondSuccess(result, result.value.map(ComponentStateSetResponse::from))
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
    route(dsRoutePath("/api/design-systems/catalog/state-sets")) {
        get {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@get call.respondFailure(DsFailure.Forbidden)
            when (val result = list.execute(context)) {
                is DsResult.Success -> call.respondSuccess(result, result.value.map(ComponentStateSetResponse::from))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        get("/{id}") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@get call.respondFailure(DsFailure.Forbidden)
            val id = call.parameters["id"].toUuidOrNull()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            when (val result = get.execute(context, id)) {
                is DsResult.Success -> call.respondSuccess(result, ComponentStateSetResponse.from(result.value))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        post("/resolve") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@post call.respondFailure(DsFailure.Forbidden)
            val request = runCatching { call.receive<ResolveStateSetRequest>() }.getOrNull()
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            if (request.stateIds.size > MAX_STATE_SET_SIZE) {
                return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            }
            val stateIds = request.stateIds.map { it.toUuidOrNull() }
            if (stateIds.any { it == null }) {
                return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            }
            when (
                val result = resolve.execute(
                    context.withIdempotentResponse { value: com.dsbuilder.ds.components.domain.ResolvedStateSet ->
                        json.encodeToString(ResolvedStateSetResponse.from(value))
                    },
                    stateIds.filterNotNull(),
                    call.request.headers["Idempotency-Key"],
                )
            ) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    if (result.value.created) HttpStatusCode.Created else HttpStatusCode.OK,
                    ResolvedStateSetResponse.from(result.value),
                )
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
    }
}

private const val MAX_STATE_SET_SIZE = 32
