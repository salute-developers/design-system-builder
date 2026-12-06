package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.core.domain.DesignSystemVisibility
import com.dsbuilder.ds.core.presentation.OkResponse
import com.dsbuilder.ds.core.presentation.TrustedDsRequestContextMapper
import com.dsbuilder.ds.core.presentation.dsPathDesignSystemId
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.modelReadContext
import com.dsbuilder.ds.core.presentation.repeatableMutation
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.core.presentation.tokenIdFilter
import com.dsbuilder.ds.designsystems.application.CreateDesignSystem
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.DeleteDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.GetDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentStylesUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentsUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemTokensUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemsUseCase
import com.dsbuilder.ds.designsystems.application.UpdateDesignSystem
import com.dsbuilder.ds.designsystems.application.UpdateDesignSystemUseCase
import com.dsbuilder.ds.designsystems.domain.DesignSystem
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Registers design-system CRUD routes. */
@Suppress("CyclomaticComplexMethod", "LongMethod", "LongParameterList")
fun Route.designSystemRoutes(
    evaluator: PolicyEvaluator,
    list: ListDesignSystemsUseCase,
    get: GetDesignSystemUseCase,
    create: CreateDesignSystemUseCase,
    options: com.dsbuilder.ds.designsystems.application.ListComposeSeedOptionsUseCase,
    update: UpdateDesignSystemUseCase,
    delete: DeleteDesignSystemUseCase,
    listComponents: ListDesignSystemComponentsUseCase,
    listTokens: ListDesignSystemTokensUseCase,
    listComponentStyles: ListDesignSystemComponentStylesUseCase,
    json: Json,
) {
    route(dsRoutePath("/api/design-systems")) {
        get {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(), evaluator, call.request.queryParameters["versionId"],
            ) ?: return@get call.respondFailure(DsFailure.Forbidden)
            when (val result = list.execute(context)) {
                is DsResult.Success -> call.respondSuccess(result, result.value.map(DesignSystemResponse::from))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        get("/compose-core-options") {
            val context = TrustedDsRequestContextMapper.map(call.dsTrustedHeaders(), evaluator, null)
                ?: return@get call.respondFailure(DsFailure.Forbidden)
            val cursor = call.request.queryParameters["cursor"]?.let {
                it.canonicalUuid() ?: return@get call.respondFailure(
                    DsFailure.InvalidRequest(
                        "INVALID_CORE_CURSOR",
                        message = "Некорректный курсор. Обновите список версий.",
                    ),
                )
            }
            when (val result = options.execute(context, cursor)) {
                is DsResult.Success -> call.respondSuccess(result, ComposeSeedOptionsResponse.from(result.value))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        get("/{designSystemId}") {
            val context = call.modelReadContext(evaluator) ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            when (val result = get.execute(context, DesignSystemId(id))) {
                is DsResult.Success -> call.respondSuccess(result, DesignSystemResponse.from(result.value))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        post {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@post call.respondFailure(DsFailure.Forbidden)
            val request = call.receive<CreateDesignSystemRequest>()
            val command = request.toCommand()
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            val createContext = context.withIdempotentResponse<DesignSystem> {
                json.encodeToString(DesignSystemResponse.serializer(), DesignSystemResponse.from(it))
            }
            val release = request.composeCoreReleaseId?.let {
                it.canonicalUuid() ?: return@post call.respondFailure(
                    DsFailure.InvalidRequest(
                        "INVALID_COMPOSE_RELEASE",
                        message = "Некорректный идентификатор Core. Выберите версию из списка.",
                    ),
                )
            }
            when (
                val result = create.execute(
                    createContext,
                    command,
                    call.dsTrustedHeaders()["Idempotency-Key"],
                    release,
                )
            ) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    HttpStatusCode.Created,
                    DesignSystemResponse.from(result.value),
                )
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        patch("/{designSystemId}") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@patch call.respondFailure(DsFailure.Forbidden)
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val payload = call.receive<JsonObject>()
            val request = runCatching {
                json.decodeFromJsonElement(UpdateDesignSystemRequest.serializer(), payload)
            }.getOrNull()
                ?: return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            if ("visibility" in payload && request.visibility == null) {
                return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            }
            val command = request.toCommand("description" in payload)
                ?: return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            val mutation = call.repeatableMutation(context, payload, json = json, response = DesignSystemResponse::from)
            when (val result = update.execute(mutation, DesignSystemId(id), command)) {
                is DsResult.Success -> call.respondSuccess(result, DesignSystemResponse.from(result.value))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        delete("/{designSystemId}") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@delete call.respondFailure(DsFailure.Forbidden)
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@delete call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val mutation = call.repeatableMutation(context, null, json = json) { _: Unit -> OkResponse() }
            when (val result = delete.execute(mutation, DesignSystemId(id))) {
                is DsResult.Success -> call.respondSuccess(result, OkResponse())
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        get("/{designSystemId}/components") {
            val context = call.modelReadContext(evaluator) ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            when (
                val result = listComponents.execute(
                    context,
                    DesignSystemId(id),
                    call.request.queryParameters["query"],
                )
            ) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    result.value.map(DesignSystemComponentSummaryResponse::from),
                )
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        get("/{designSystemId}/tokens") {
            val context = call.modelReadContext(evaluator) ?: return@get
            val tokenIds = call.tokenIdFilter() ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val type = call.request.queryParameters["type"]
            if (type != null && type !in TokenTypes) {
                return@get call.respondFailure(DsFailure.InvalidRequest("Invalid token type '$type'"))
            }
            when (
                val result = listTokens.execute(
                    context.copy(readQuery = context.readQuery.copy(tokenIds = tokenIds)),
                    DesignSystemId(id),
                    type,
                    call.request.queryParameters["query"],
                )
            ) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    result.value.map(DesignSystemTokenSummaryResponse::from),
                )
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        get("/{designSystemId}/components/{componentId}/styles") {
            val context = call.modelReadContext(evaluator) ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val componentId = call.parameters["componentId"]?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_component_id"))
            when (val result = listComponentStyles.execute(context, DesignSystemId(id), componentId)) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    result.value.map(DesignSystemStyleSummaryResponse::from),
                )
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
    }
}

private val TokenTypes = setOf("color", "gradient", "typography", "fontFamily", "spacing", "shape", "shadow")

@Suppress("ReturnCount")
private fun CreateDesignSystemRequest.toCommand(): CreateDesignSystem? {
    val normalizedName = name.trim()
    val normalizedProjectName = projectName.trim()
    val normalizedDescription = description?.trim()
    if (normalizedName.isEmpty() || normalizedName.length > 255) return null
    if (normalizedProjectName.isEmpty() || normalizedProjectName.length > 255) return null
    if (normalizedDescription != null && normalizedDescription.length > 1000) return null
    return CreateDesignSystem(normalizedName, normalizedProjectName, normalizedDescription)
}

@Suppress("ReturnCount") // Невалидный PATCH отклоняется целиком до начала транзакции.
private fun UpdateDesignSystemRequest.toCommand(descriptionPresent: Boolean): UpdateDesignSystem? {
    val normalizedName = name?.trim()
    val normalizedDescription = description?.trim()
    if (normalizedName != null && (normalizedName.isEmpty() || normalizedName.length > 255)) return null
    if (normalizedDescription != null && normalizedDescription.length > 1000) return null
    val visibility = visibility?.let {
        DesignSystemVisibility.parse(it) ?: return null
    }
    return UpdateDesignSystem(normalizedName, normalizedDescription, descriptionPresent, visibility)
}

private fun String.toUuid(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()

private fun String.canonicalUuid(): UUID? = toUuid()?.takeIf { it.toString().equals(this, ignoreCase = true) }
