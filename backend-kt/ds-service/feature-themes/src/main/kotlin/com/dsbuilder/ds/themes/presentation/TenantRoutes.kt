package com.dsbuilder.ds.themes.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.core.presentation.OkResponse
import com.dsbuilder.ds.core.presentation.TrustedDsRequestContextMapper
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.repeatableMutation
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.core.presentation.tokenIdFilter
import com.dsbuilder.ds.themes.application.CreateTenant
import com.dsbuilder.ds.themes.application.CreateTenantUseCase
import com.dsbuilder.ds.themes.application.DeleteTenantUseCase
import com.dsbuilder.ds.themes.application.DuplicateTenant
import com.dsbuilder.ds.themes.application.DuplicateTenantUseCase
import com.dsbuilder.ds.themes.application.GetTenantTokenValuesUseCase
import com.dsbuilder.ds.themes.application.GetTenantUseCase
import com.dsbuilder.ds.themes.application.ListTenantsUseCase
import com.dsbuilder.ds.themes.application.SaveTenantTokenValues
import com.dsbuilder.ds.themes.application.SaveTenantTokenValuesUseCase
import com.dsbuilder.ds.themes.application.TenantTokenValuesSaveOutcome
import com.dsbuilder.ds.themes.application.UpdateTenant
import com.dsbuilder.ds.themes.application.UpdateTenantUseCase
import com.dsbuilder.ds.themes.domain.ColorConfiguration
import com.dsbuilder.ds.themes.domain.Tenant
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import com.dsbuilder.ds.themes.domain.ThemeProfile
import com.dsbuilder.ds.themes.domain.ThemeTokenMode
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Registers external `tenants` routes for the themes feature. */
@Suppress("CyclomaticComplexMethod", "LongMethod", "LongParameterList")
fun Route.tenantRoutes(
    evaluator: PolicyEvaluator,
    list: ListTenantsUseCase,
    get: GetTenantUseCase,
    create: CreateTenantUseCase,
    duplicate: DuplicateTenantUseCase,
    update: UpdateTenantUseCase,
    delete: DeleteTenantUseCase,
    getTokenValues: GetTenantTokenValuesUseCase,
    saveTokenValues: SaveTenantTokenValuesUseCase,
    json: Json,
) {
    route(dsRoutePath("/api/design-systems/{designSystemId}/tenants")) {
        get {
            val context = call.modelRequestContext(evaluator) ?: return@get
            when (val result = list.execute(context)) {
                is DsResult.Success -> call.respondSuccess(result, result.value.map(TenantResponse::from))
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
            val id = call.parameters["id"]?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            when (val result = get.execute(context, id)) {
                is DsResult.Success -> call.respondSuccess(result, TenantResponse.from(result.value))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        get("/{id}/token-values") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@get call.respondFailure(DsFailure.Forbidden)
            val id = call.parameters["id"]?.toUuid()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val typeNames = call.request.queryParameters["types"]?.split(',')
            val types = typeNames.orEmpty().mapNotNull(com.dsbuilder.ds.themes.domain.ThemeTokenType::fromWire).toSet()
            if (typeNames != null && (typeNames.any(String::isBlank) || types.size != typeNames.distinct().size)) {
                return@get call.respondFailure(DsFailure.InvalidRequest("invalid_token_types"))
            }
            val platformNames = call.request.queryParameters["platforms"]?.split(',')
            val platforms = platformNames.orEmpty()
                .mapNotNull(com.dsbuilder.ds.themes.domain.ThemeTokenPlatform::fromWire)
                .toSet()
            if (platformNames != null && platforms.size != platformNames.size) {
                return@get call.respondFailure(DsFailure.InvalidRequest("invalid_platforms"))
            }
            val tokenIds = call.tokenIdFilter() ?: return@get
            when (val result = getTokenValues.execute(context, id, types, platforms, tokenIds)) {
                is DsResult.Success -> call.respondSuccess(result, result.value.map(TenantTokenValueResponse::from))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        put("/{id}/token-values") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@put call.respondFailure(DsFailure.Forbidden)
            val id = call.parameters["id"]?.toUuid()
                ?: return@put call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val request = runCatching { call.receive<BatchSaveTenantTokenValuesRequest>() }.getOrNull()
                ?: return@put call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            val command = request.toCommand()
                ?: return@put call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            val mutation = call.repeatableMutation(context, request, json = json) {
                    value: TenantTokenValuesSaveOutcome.Saved ->
                TenantTokenValuesSaveResponse(value.editRevision, value.values.map(TenantTokenValueResponse::from))
            }
            when (val result = saveTokenValues.execute(mutation, id, command)) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    TenantTokenValuesSaveResponse(
                        result.value.editRevision,
                        result.value.values.map(TenantTokenValueResponse::from),
                    ),
                )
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
            val request = call.receive<CreateTenantRequest>()
            val designSystemId = context.designSystemId
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            val profile = ThemeProfile.fromWire(request.profile)
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            if (!request.valid() || (profile == ThemeProfile.CUSTOM && request.customPalette == null)) {
                return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            }
            val initialValues = request.values.map { value ->
                value.toInput() ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            }
            val command = CreateTenant(
                designSystemId,
                request.name.trim().replace(Regex("\\s+"), " "),
                request.description?.trim(),
                ColorConfiguration(profile = profile, customPalette = request.customPalette?.toDomain()),
                initialValues,
            )
            val createContext = context.withIdempotentResponse<Tenant> {
                json.encodeToString(TenantResponse.serializer(), TenantResponse.from(it))
            }
            when (val result = create.execute(createContext, command, call.request.headers["Idempotency-Key"])) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    HttpStatusCode.Created,
                    TenantResponse.from(result.value),
                )
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        post("/{id}/duplicates") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@post call.respondFailure(DsFailure.Forbidden)
            val designSystemId = context.designSystemId
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            val id = call.parameters["id"]?.toUuid()
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val request = runCatching { call.receive<DuplicateTenantRequest>() }.getOrNull()
                ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            val name = request.name.trim().replace(Regex("\\s+"), " ")
            if (name.length > MAX_TENANT_NAME_LENGTH) {
                return@post call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            }
            val command = DuplicateTenant(designSystemId, id, name)
            val duplicateContext = context.withIdempotentResponse<Tenant> {
                json.encodeToString(TenantResponse.serializer(), TenantResponse.from(it))
            }
            when (val result = duplicate.execute(duplicateContext, command, call.request.headers["Idempotency-Key"])) {
                is DsResult.Success -> call.respondSuccess(
                    result,
                    HttpStatusCode.Created,
                    TenantResponse.from(result.value),
                )
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        patch("/{id}") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@patch call.respondFailure(DsFailure.Forbidden)
            val id = call.parameters["id"]?.toUuid()
                ?: return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val payload = call.receive<JsonObject>()
            val request = runCatching {
                json.decodeFromJsonElement(UpdateTenantRequest.serializer(), payload)
            }.getOrNull()
                ?: return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            if (!request.valid() || ("colorConfig" in payload && request.colorConfig == null)) {
                return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_body"))
            }
            val command = UpdateTenant(
                request.name?.trim()?.replace(Regex("\\s+"), " "),
                "name" in payload,
                request.description?.trim(),
                "description" in payload,
                request.colorConfig?.toDomain(),
                "colorConfig" in payload,
            )
            val mutation = call.repeatableMutation(context, payload, json = json, response = TenantResponse::from)
            when (val result = update.execute(mutation, id, command)) {
                is DsResult.Success -> call.respondSuccess(result, TenantResponse.from(result.value))
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
        delete("/{id}") {
            val context = TrustedDsRequestContextMapper.map(
                call.dsTrustedHeaders(),
                evaluator,
                call.request.queryParameters["versionId"],
            )
                ?: return@delete call.respondFailure(DsFailure.Forbidden)
            val id = call.parameters["id"]?.toUuid()
                ?: return@delete call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
            val mutation = call.repeatableMutation(context, null, json = json) { _: Unit -> OkResponse() }
            when (val result = delete.execute(mutation, id)) {
                is DsResult.Success -> call.respondSuccess(result, OkResponse())
                is DsResult.Failure -> call.respondFailure(result.error)
            }
        }
    }
}

/** Предел названия темы из `theme-lifecycle`; создание и правка пока допускают 255 символов. */
private const val MAX_TENANT_NAME_LENGTH = 80

private fun CreateTenantRequest.valid() = name.trim().isNotEmpty() && name.trim().length <= 255 &&
    (description?.trim()?.length ?: 0) <= 1000

private fun UpdateTenantRequest.valid() = (name?.trim()?.length ?: 0) <= 255 &&
    (description?.trim()?.length ?: 0) <= 1000

private fun BatchSaveTenantTokenValuesRequest.toCommand(): SaveTenantTokenValues? {
    if (editRevision < 0) return null
    val inputs = values.map { value -> value.toInput() ?: return null }
    return SaveTenantTokenValues(editRevision, inputs)
}

@Suppress("ReturnCount")
private fun BatchSaveTenantTokenValuesRequest.Value.toInput(): TenantTokenValueInput? {
    val tokenId = tokenId.toUuid() ?: return null
    val paletteId = paletteId?.toUuid() ?: if (paletteId == null) null else return null
    val platform = ThemeTokenPlatform.fromWire(platform) ?: return null
    val mode = mode?.let(ThemeTokenMode::fromWire) ?: if (mode == null) null else return null
    if (baseRevision < 0) return null
    return TenantTokenValueInput(tokenId, platform, mode, paletteId, value, baseRevision)
}

private fun String.toUuid(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()
