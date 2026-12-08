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
    attributes.put(DsFailureOutcome, failure.telemetryOutcome())
    val error = if (failure is DsFailure.InvalidRequest && !failure.isDomainCode()) {
        if (failure.code == "invalid_body") {
            legacyValidationError()?.invoke() ?: failure.validationError()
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

private fun ApplicationCall.legacyValidationError() = attributes.getOrNull(LegacyValidationError)?.provider

private val DsFailureOutcome = AttributeKey<String>("DsFailureOutcome")
private val LegacyValidationError = AttributeKey<LegacyValidationProvider>("LegacyValidationError")

private class LegacyValidationProvider(
    val provider: suspend () -> kotlinx.serialization.json.JsonElement?,
)

private fun DsFailure.telemetryOutcome(): String = when (this) {
    DsFailure.Forbidden -> "rbac_denied"
    DsFailure.NotFound -> "ownership_or_missing"
    is DsFailure.InvalidRequest -> if (transactionFailure) "transaction_failure" else "invalid_request"
    is DsFailure.Conflict -> if (transactionFailure) "transaction_failure" else "constraint_conflict"
    is DsFailure.Unprocessable -> "unprocessable"
    is DsFailure.DependencyUnavailable -> "dependency_unavailable"
    DsFailure.TechnicalFailure -> "transaction_failure"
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
fun DsFailure.status() = when (this) {
    is DsFailure.InvalidRequest -> HttpStatusCode.BadRequest
    DsFailure.Forbidden -> HttpStatusCode.Forbidden
    DsFailure.NotFound -> HttpStatusCode.NotFound
    is DsFailure.Conflict -> HttpStatusCode.Conflict
    is DsFailure.Unprocessable -> HttpStatusCode.UnprocessableEntity
    is DsFailure.DependencyUnavailable -> HttpStatusCode.ServiceUnavailable
    DsFailure.TechnicalFailure -> HttpStatusCode.InternalServerError
}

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
        details = details.takeIf { it.isNotEmpty() }?.let { values ->
            buildJsonObject {
                values.forEach { (name, numbers) ->
                    put(
                        name,
                        buildJsonArray { numbers.forEach { add(JsonPrimitive(it)) } },
                    )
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
    DsFailure.Forbidden -> ErrorResponse("Forbidden")
    DsFailure.NotFound -> ErrorResponse("Not found")
    is DsFailure.DependencyUnavailable -> ErrorResponse("Dependency unavailable")
    DsFailure.TechnicalFailure -> ErrorResponse("Internal server error")
}

private fun Map<String, String>.toErrorDetails() = takeIf { it.isNotEmpty() }?.let { values ->
    buildJsonObject { values.forEach { (name, value) -> put(name, value) } }
}

private fun DsFailure.InvalidRequest.invalidRequestDetails() = if (details.isEmpty() && listDetails.isEmpty()) {
    null
} else {
    buildJsonObject {
        details.forEach { (name, value) -> put(name, value) }
        listDetails.forEach { (name, values) -> put(name, buildJsonArray { values.forEach { add(it) } }) }
    }
}
