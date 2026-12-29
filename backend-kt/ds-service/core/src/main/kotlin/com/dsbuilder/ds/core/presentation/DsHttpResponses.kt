package com.dsbuilder.ds.core.presentation

import com.dsbuilder.ds.core.application.DsFailure
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.util.AttributeKey
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Maps typed application failures to the stable JSON error envelope. */
suspend fun ApplicationCall.respondFailure(failure: DsFailure) {
    attributes.put(DsFailureOutcome, failure.httpKind().outcome)
    val error = if (failure is DsFailure.InvalidRequest && !failure.isDomainCode()) {
        if (failure.code == "invalid_body") {
            attributes.getOrNull(LegacyValidationError)?.provider?.invoke() ?: failure.validationError()
        } else {
            failure.validationError()
        }
    } else {
        null
    }
    respond(
        failure.status(),
        error?.let { ErrorResponse(it, message = (failure as? DsFailure.InvalidRequest)?.message) }
            ?: failure.toErrorResponse(),
    )
}

/** Returns the application outcome recorded at the actual failure boundary. */
fun ApplicationCall.dsFailureOutcome(): String? = attributes.getOrNull(DsFailureOutcome)

/** Records a non-[DsFailure] outcome handled by the application boundary. */
fun ApplicationCall.markDsFailureOutcome(outcome: String) {
    attributes.put(DsFailureOutcome, outcome)
}

/** Installs the route-aware legacy validation adapter for this call. */
fun ApplicationCall.installLegacyValidationError(provider: suspend () -> kotlinx.serialization.json.JsonElement?) {
    attributes.put(LegacyValidationError, LegacyValidationProvider(provider))
}

private val DsFailureOutcome = AttributeKey<String>("DsFailureOutcome")
private val LegacyValidationError = AttributeKey<LegacyValidationProvider>("LegacyValidationError")

private class LegacyValidationProvider(
    val provider: suspend () -> kotlinx.serialization.json.JsonElement?,
)

private enum class FailureHttpKind(
    val status: HttpStatusCode,
    val outcome: String,
    val message: String? = null,
) {
    INVALID(HttpStatusCode.BadRequest, "invalid_request"),
    INVALID_TRANSACTION(HttpStatusCode.BadRequest, "transaction_failure"),
    FORBIDDEN(HttpStatusCode.Forbidden, "rbac_denied", "Forbidden"),
    NOT_FOUND(HttpStatusCode.NotFound, "ownership_or_missing", "Not found"),
    CONFLICT(HttpStatusCode.Conflict, "constraint_conflict"),
    CONFLICT_TRANSACTION(HttpStatusCode.Conflict, "transaction_failure"),
    UNPROCESSABLE(HttpStatusCode.UnprocessableEntity, "unprocessable"),
    DEPENDENCY(HttpStatusCode.ServiceUnavailable, "dependency_unavailable", "Dependency unavailable"),
    TECHNICAL(HttpStatusCode.InternalServerError, "transaction_failure", "Internal server error"),
}

private fun DsFailure.httpKind(): FailureHttpKind = when (this) {
    is DsFailure.InvalidRequest ->
        if (transactionFailure) FailureHttpKind.INVALID_TRANSACTION else FailureHttpKind.INVALID
    DsFailure.Forbidden -> FailureHttpKind.FORBIDDEN
    DsFailure.NotFound -> FailureHttpKind.NOT_FOUND
    is DsFailure.Conflict ->
        if (transactionFailure) FailureHttpKind.CONFLICT_TRANSACTION else FailureHttpKind.CONFLICT
    is DsFailure.Unprocessable -> FailureHttpKind.UNPROCESSABLE
    is DsFailure.DependencyUnavailable -> FailureHttpKind.DEPENDENCY
    DsFailure.TechnicalFailure -> FailureHttpKind.TECHNICAL
}

private fun DsFailure.InvalidRequest.validationError() = buildJsonObject {
    val parameter = code.removePrefix("invalid_").takeUnless { it == code || it == "body" }
        ?.split(
            '_',
        )?.let { words -> words.first() + words.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercase) } }
    put(
        "formErrors",
        buildJsonArray {},
    )
    put(
        "fieldErrors",
        buildJsonObject {
            parameter?.let { field -> put(field, buildJsonArray { add(JsonPrimitive("Must be a valid UUID")) }) }
        },
    )
}

/** HTTP-статус сохранённого результата. */
fun DsFailure.status(): HttpStatusCode = httpKind().status

/** Предметный код отказа (`INVALID_TOKEN_VALUE`) — в отличие от legacy-кодов проверки полей (`invalid_body`). */
private fun DsFailure.InvalidRequest.isDomainCode() = DOMAIN_CODE.matches(code) || code in LOWERCASE_DOMAIN_CODES

private val DOMAIN_CODE = Regex("^[A-Z][A-Z0-9_]+$")

/** Предметные коды каталога иконок, которые публичный контракт задаёт строчными буквами. */
private val LOWERCASE_DOMAIN_CODES = setOf(
    "unsafe_svg",
    "legacy_key_collision",
    "unknown_icon",
    "invalid_enum_value",
    "invalid_enum_declaration",
)

/** Безопасная публичная ошибка для HTTP и сохранённых операций. */
fun DsFailure.toErrorResponse() = when (this) {
    is DsFailure.Conflict -> ErrorResponse(
        error = JsonPrimitive(code),
        message = message,
        code = code,
        editRevision = editRevision,
        draftId = draftId,
        draftRevision = draftRevision,
        coreContext = coreContext?.let(::coreReadContextJson),
        blockingCount = blockingCount,
        compatibilityPath = compatibilityPath,
        details = (details.isNotEmpty() || textDetails.isNotEmpty()).takeIf { it }?.let {
            buildJsonObject {
                details.forEach { (name, numbers) ->
                    put(
                        name,
                        buildJsonArray { numbers.forEach { add(JsonPrimitive(it)) } },
                    )
                }
                textDetails.forEach { (name, texts) ->
                    put(name, buildJsonArray { texts.forEach { add(JsonPrimitive(it)) } })
                }
            }
        },
    )
    is DsFailure.InvalidRequest -> ErrorResponse(
        error = JsonPrimitive(code),
        message = message,
        code = code,
        details = invalidRequestDetails(),
    )
    is DsFailure.Unprocessable -> ErrorResponse(
        error = JsonPrimitive(code),
        code = code.takeIf { details != null || fields.isNotEmpty() },
        message = message,
        details = details ?: fields.toErrorDetails(),
    )
    DsFailure.Forbidden,
    DsFailure.NotFound,
    is DsFailure.DependencyUnavailable,
    DsFailure.TechnicalFailure,
    -> ErrorResponse(requireNotNull(httpKind().message))
}

private fun Map<String, String>.toErrorDetails() = takeIf { it.isNotEmpty() }?.let { values ->
    buildJsonObject { values.forEach { (name, value) -> put(name, value) } }
}

private fun DsFailure.InvalidRequest.invalidRequestDetails() = buildJsonObject {
    details.forEach { (name, value) -> put(name, value) }
    listDetails.forEach { (name, values) -> put(name, buildJsonArray { values.forEach { add(it) } }) }
}.takeIf { it.isNotEmpty() }
