package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.core.presentation.ErrorResponse
import com.dsbuilder.ds.core.presentation.TrustedDsRequestContextMapper
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.designsystems.application.ImportDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ImportedDesignSystem
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import java.io.IOException

/** Принимает исходный ZIP; сценарий приложения владеет всеми записями импорта. */
fun Route.themeImportRoutes(evaluator: PolicyEvaluator, useCase: ImportDesignSystemUseCase, json: Json) {
    post(dsRoutePath("/api/design-systems/import")) {
        val context = TrustedDsRequestContextMapper.map(call.dsTrustedHeaders(), evaluator)
            ?: return@post call.respondFailure(DsFailure.Forbidden)
        val authorized = useCase.authorize(context)
        if (authorized is DsResult.Failure) return@post call.respondFailure(authorized.error)
        val multipart = runCatching { call.request.contentType().match(ContentType.MultiPart.FormData) }
            .getOrDefault(false)
        if (!multipart) return@post call.respondFailure(DsFailure.InvalidRequest("THEME_ARCHIVE_INVALID"))
        val upload = call.readThemeUpload()
        if (upload.tooLarge) return@post call.archiveTooLarge()
        val archive = upload.archive
        if (upload.invalid || archive == null) {
            return@post call.respondFailure(DsFailure.InvalidRequest("THEME_ARCHIVE_INVALID"))
        }
        val importContext = context.withIdempotentResponse<ImportedDesignSystem> {
            json.encodeToString(ThemeImportResponse.serializer(), ThemeImportResponse.from(it))
        }
        when (
            val result = useCase.execute(
                importContext,
                archive,
                upload.name,
                upload.projectName,
                call.dsTrustedHeaders()["Idempotency-Key"],
            )
        ) {
            is DsResult.Success -> call.respondSuccess(
                result,
                HttpStatusCode.Created,
                ThemeImportResponse.from(result.value),
            )
            is DsResult.Failure -> if (
                (result.error as? DsFailure.InvalidRequest)?.code == "THEME_ARCHIVE_TOO_LARGE"
            ) {
                call.archiveTooLarge()
            } else {
                call.respondFailure(result.error)
            }
        }
    }
}

private class ThemeUpload {
    var archive: ByteArray? = null
    var name: String? = null
    var projectName: String? = null
    var tooLarge = false
    var invalid = false
}

private suspend fun ApplicationCall.readThemeUpload(): ThemeUpload {
    val result = ThemeUpload()
    val seen = hashSetOf<String?>()
    try {
        receiveMultipart(formFieldLimit = ARCHIVE_LIMIT + 1).forEachPart { part ->
            try {
                if (!seen.add(part.name)) result.invalid = true
                when {
                    part.name == "archive" && part is PartData.FileItem -> {
                        val bytes = part.provider().readRemaining(ARCHIVE_LIMIT + 1).readByteArray()
                        if (bytes.size > ARCHIVE_LIMIT) result.tooLarge = true else result.archive = bytes
                    }
                    part is PartData.FormItem && part.value.length <= 255 -> when (part.name) {
                        "name" -> result.name = part.value
                        "projectName" -> result.projectName = part.value
                        else -> result.invalid = true
                    }
                    else -> result.invalid = true
                }
            } finally {
                part.dispose()
            }
        }
    } catch (_: IllegalArgumentException) {
        result.invalid = true
    } catch (failure: IOException) {
        if (failure.isThemeImportLimitFailure()) {
            result.tooLarge = true
        } else {
            result.invalid = true
        }
    }
    return result
}

private suspend fun ApplicationCall.archiveTooLarge() = respond(
    HttpStatusCode.PayloadTooLarge,
    ErrorResponse("THEME_ARCHIVE_TOO_LARGE", message = "Архив темы превышает допустимый размер"),
)

private const val ARCHIVE_LIMIT = 8L * 1024 * 1024

/** Два варианта лимита Ktor: объявленная длина части и потоковый поиск следующей границы. */
fun Throwable.isThemeImportLimitFailure(): Boolean {
    val text = message.orEmpty()
    return this is IOException && (
        text.startsWith("Multipart content length exceeds limit") ||
            text.startsWith("Limit of ") && text.contains("bytes exceeded while searching")
        )
}
