package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.presentation.ErrorResponse
import com.dsbuilder.ds.core.presentation.markDsFailureOutcome
import com.dsbuilder.ds.designsystems.presentation.isThemeImportLimitFailure
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import kotlinx.serialization.json.Json

/** Ошибка производителя multipart может покинуть обработчик части через родительскую coroutine Ktor. */
internal suspend fun ApplicationCall.respondThemeImportFailure(cause: Throwable): Boolean {
    val path = request.path()
    if (!path.endsWith("/design-systems/import") && !path.endsWith("/tenants/import")) return false
    val failures = generateSequence(cause) { it.cause }.take(8).toList()
    return when {
        failures.any { it.isThemeImportLimitFailure() } -> {
            markDsFailureOutcome("invalid_request")
            respondText(
                Json.encodeToString(
                    ErrorResponse.serializer(),
                    ErrorResponse(
                        "THEME_ARCHIVE_TOO_LARGE",
                        message = "Архив темы превышает допустимый размер",
                    ),
                ),
                ContentType.Application.Json,
                HttpStatusCode.PayloadTooLarge,
            )
            true
        }
        failures.any { it is NumberFormatException } -> {
            markDsFailureOutcome("invalid_request")
            respondText(
                Json.encodeToString(
                    ErrorResponse.serializer(),
                    ErrorResponse(
                        "THEME_ARCHIVE_INVALID",
                        message = "Некорректный multipart-запрос",
                    ),
                ),
                ContentType.Application.Json,
                HttpStatusCode.BadRequest,
            )
            true
        }
        else -> false
    }
}
