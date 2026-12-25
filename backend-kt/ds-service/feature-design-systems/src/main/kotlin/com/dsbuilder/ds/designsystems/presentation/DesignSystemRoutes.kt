package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.authorization.ProjectActorType
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.core.domain.DesignSystemVisibility
import com.dsbuilder.ds.core.presentation.OkResponse
import com.dsbuilder.ds.core.presentation.TrustedDsRequestContextMapper
import com.dsbuilder.ds.core.presentation.creationOperationLocation
import com.dsbuilder.ds.core.presentation.dsPathDesignSystemId
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.repeatableMutation
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondResult
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.core.presentation.tokenIdFilter
import com.dsbuilder.ds.designsystems.application.CreateDesignSystem
import com.dsbuilder.ds.designsystems.application.CreateDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.DeleteDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.GetCreationStatusUseCase
import com.dsbuilder.ds.designsystems.application.GetDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentStylesUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemComponentsUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemTokensUseCase
import com.dsbuilder.ds.designsystems.application.ListDesignSystemsUseCase
import com.dsbuilder.ds.designsystems.application.StartCreationUseCase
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
    startCreation: StartCreationUseCase,
    getCreationStatus: GetCreationStatusUseCase,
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
            call.respondResult(list.execute(context)) { it.map(DesignSystemResponse::from) }
        }
        get("/creation-operations/{operationId}") {
            call.response.headers.append("Cache-Control", "private, no-store")
            val context = TrustedDsRequestContextMapper.map(call.dsTrustedHeaders(), evaluator, null)
                ?: return@get call.respondFailure(DsFailure.Forbidden)
            val id = call.pathParameters["operationId"]?.canonicalUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            call.respondResult(getCreationStatus.execute(context, id)) { creationStatus(it, json) }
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
            call.respondResult(options.execute(context, cursor)) { ComposeSeedOptionsResponse.from(it) }
        }
        get("/{designSystemId}") {
            val context = call.modelRequestContext(evaluator) ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            call.respondResult(get.execute(context, DesignSystemId(id))) { DesignSystemResponse.from(it) }
        }
        post {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@post call.respondFailure(DsFailure.Forbidden)
            val request = call.receive<CreateDesignSystemRequest>()
            val platforms = request.platforms()
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_seed_platforms"))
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
            val asynchronous = call.request.headers["Prefer"]?.split(',')?.any {
                it.trim().equals("respond-async", ignoreCase = true)
            } == true
            if (asynchronous && release == null && context.principal.type == ProjectActorType.USER) {
                when (
                    val result = startCreation.execute(
                        context,
                        command,
                        call.dsTrustedHeaders()["Idempotency-Key"],
                        call.dsTrustedHeaders()["X-Verified-OAuth-Client"],
                        platforms,
                    )
                ) {
                    is DsResult.Failure -> call.respondFailure(result.error)
                    is DsResult.Success -> {
                        call.creationOperationLocation(result.value.id)
                        call.respondSuccess(result, HttpStatusCode.Accepted, creationStatus(result.value, json))
                    }
                }
                return@post
            }
            call.respondResult(
                create.execute(
                    createContext,
                    command,
                    call.dsTrustedHeaders()["Idempotency-Key"],
                    release,
                    call.dsTrustedHeaders()["X-Verified-OAuth-Client"],
                    platforms,
                ),
                HttpStatusCode.Created,
            ) { DesignSystemResponse.from(it) }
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
            call.respondResult(update.execute(mutation, DesignSystemId(id), command)) { DesignSystemResponse.from(it) }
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
            call.respondResult(delete.execute(mutation, DesignSystemId(id))) { OkResponse() }
        }
        get("/{designSystemId}/components") {
            val context = call.modelRequestContext(evaluator) ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            call.respondResult(
                listComponents.execute(
                    context,
                    DesignSystemId(id),
                    call.request.queryParameters["query"],
                ),
            ) { it.map(DesignSystemComponentSummaryResponse::from) }
        }
        get("/{designSystemId}/tokens") {
            val context = call.modelRequestContext(evaluator) ?: return@get
            val tokenIds = call.tokenIdFilter() ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val type = call.request.queryParameters["type"]
            if (type != null && type !in TokenTypes) {
                return@get call.respondFailure(DsFailure.InvalidRequest("Invalid token type '$type'"))
            }
            call.respondResult(
                listTokens.execute(
                    context.copy(readQuery = context.readQuery.copy(tokenIds = tokenIds)),
                    DesignSystemId(id),
                    type,
                    call.request.queryParameters["query"],
                ),
            ) { it.map(DesignSystemTokenSummaryResponse::from) }
        }
        get("/{designSystemId}/components/{componentId}/styles") {
            val context = call.modelRequestContext(evaluator) ?: return@get
            val id = call.dsPathDesignSystemId()?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val componentId = call.parameters["componentId"]?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_component_id"))
            call.respondResult(listComponentStyles.execute(context, DesignSystemId(id), componentId)) {
                it.map(DesignSystemStyleSummaryResponse::from)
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
    if (normalizedName.length !in 1..255) return null
    if (normalizedProjectName.length !in 1..255) return null
    if (normalizedDescription.orEmpty().length > 1000) return null
    return CreateDesignSystem(normalizedName, normalizedProjectName, normalizedDescription)
}

@Suppress("ReturnCount") // Невалидный PATCH отклоняется целиком до начала транзакции.
private fun UpdateDesignSystemRequest.toCommand(descriptionPresent: Boolean): UpdateDesignSystem? {
    val normalizedName = name?.trim()
    val normalizedDescription = description?.trim()
    if (normalizedName != null && normalizedName.length !in 1..255) return null
    if (normalizedDescription.orEmpty().length > 1000) return null
    val visibility = visibility?.let {
        DesignSystemVisibility.parse(it) ?: return null
    }
    return UpdateDesignSystem(normalizedName, normalizedDescription, descriptionPresent, visibility)
}

private fun String.toUuid(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()

private fun String.canonicalUuid(): UUID? = toUuid()?.takeIf { it.toString().equals(this, ignoreCase = true) }
