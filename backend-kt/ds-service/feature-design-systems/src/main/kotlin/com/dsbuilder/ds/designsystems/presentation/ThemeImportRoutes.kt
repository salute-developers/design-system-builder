package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.withIdempotentResponse
import com.dsbuilder.ds.core.presentation.ErrorResponse
import com.dsbuilder.ds.core.presentation.TrustedDsRequestContextMapper
import com.dsbuilder.ds.core.presentation.dsPathDesignSystemId
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.dsTrustedHeaders
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.designsystems.application.ExportDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ImportDesignSystemUseCase
import com.dsbuilder.ds.designsystems.application.ImportTenantsUseCase
import com.dsbuilder.ds.designsystems.application.ImportedDesignSystem
import com.dsbuilder.ds.designsystems.application.ImportedTenants
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Принимает исходный ZIP; сценарий приложения владеет всеми записями импорта. */
fun Route.themeImportRoutes(evaluator: PolicyEvaluator, useCase: ImportDesignSystemUseCase, json: Json) {
    post(dsRoutePath("/api/design-systems/import")) {
        val context = TrustedDsRequestContextMapper.map(call.dsTrustedHeaders(), evaluator)
            ?: return@post call.respondFailure(DsFailure.Forbidden)
        val authorized = useCase.authorize(context)
        if (authorized is DsResult.Failure) return@post call.respondFailure(authorized.error)
        val upload = call.readThemeUpload(setOf("name", "projectName"))
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("THEME_ARCHIVE_INVALID"))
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
                upload.fields["name"],
                upload.fields["projectName"],
                call.dsTrustedHeaders()["Idempotency-Key"],
                upload.fileName,
            )
        ) {
            is DsResult.Success -> call.respondSuccess(
                result,
                HttpStatusCode.Created,
                ThemeImportResponse.from(result.value),
            )
            is DsResult.Failure -> call.respondImportFailure(result.error)
        }
    }
}

/** Импорт тем архива в существующую дизайн-систему и экспорт дизайн-системы или темы. */
fun Route.designSystemTransferRoutes(
    evaluator: PolicyEvaluator,
    importTenants: ImportTenantsUseCase,
    export: ExportDesignSystemUseCase,
    json: Json,
) {
    importTenantsRoute(evaluator, importTenants, json)
    exportRoute(evaluator, export)
}

private fun Route.importTenantsRoute(evaluator: PolicyEvaluator, importTenants: ImportTenantsUseCase, json: Json) {
    post(dsRoutePath("/api/design-systems/{designSystemId}/tenants/import")) {
        val context = TrustedDsRequestContextMapper.map(call.dsTrustedHeaders(), evaluator)
            ?: return@post call.respondFailure(DsFailure.Forbidden)
        val designSystemId = call.dsPathDesignSystemId()?.uuid()
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        importTenants.authorize(context).let { if (it is DsResult.Failure) return@post call.respondFailure(it.error) }
        importTenants.writable(context, designSystemId)
            .let { if (it is DsResult.Failure) return@post call.respondFailure(it.error) }
        val upload = call.readThemeUpload(setOf("tenants"), fieldLimit = TENANTS_FIELD_LIMIT)
            ?: return@post call.respondFailure(DsFailure.InvalidRequest("THEME_ARCHIVE_INVALID"))
        if (upload.tooLarge) return@post call.archiveTooLarge()
        val archive = upload.archive
        if (upload.invalid || archive == null) {
            return@post call.respondFailure(DsFailure.InvalidRequest("THEME_ARCHIVE_INVALID"))
        }
        val selected = selection(json, upload.fields["tenants"])
            .getOrElse { return@post call.respondFailure(INVALID_SELECTION) }
        val importContext = context.withIdempotentResponse<ImportedTenants> {
            json.encodeToString(TenantsImportResponse.serializer(), TenantsImportResponse.from(it))
        }
        when (
            val result = importTenants.execute(
                importContext,
                designSystemId,
                archive,
                selected,
                call.dsTrustedHeaders()["Idempotency-Key"],
            )
        ) {
            is DsResult.Success -> call.respondSuccess(
                result,
                HttpStatusCode.Created,
                TenantsImportResponse.from(result.value),
            )
            is DsResult.Failure -> call.respondImportFailure(result.error)
        }
    }
}

private fun Route.exportRoute(evaluator: PolicyEvaluator, export: ExportDesignSystemUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/export")) {
        val context = TrustedDsRequestContextMapper.map(call.dsTrustedHeaders(), evaluator)
            ?: return@get call.respondFailure(DsFailure.Forbidden)
        val designSystemId = call.dsPathDesignSystemId()?.uuid()
            ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        val tenantId = call.request.queryParameters["tenantId"]?.let { raw ->
            raw.uuid() ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_tenant_id"))
        }
        when (val result = export.execute(context, designSystemId, tenantId)) {
            is DsResult.Failure -> call.respondFailure(result.error)
            is DsResult.Success -> {
                call.response.header(HttpHeaders.ContentDisposition, contentDisposition(result.value.fileName))
                call.respondBytes(result.value.bytes, ContentType("application", "zip"))
            }
        }
    }
}

/** Ответ импорта тем в существующую систему. */
@Serializable
data class TenantsImportResponse(
    /** Дизайн-система. */
    val designSystemId: String,
    /** Созданные темы. */
    val tenants: List<ImportedTenantResponse>,
) {
    companion object {
        /** Формирует DTO ответа. */
        fun from(value: ImportedTenants) = TenantsImportResponse(
            value.designSystemId.toString(),
            value.tenants.map { ImportedTenantResponse(it.id.toString(), it.name) },
        )
    }
}

/** `attachment` с ASCII-запасным `filename` (RFC 6266) и `filename*` в UTF-8 (RFC 5987). */
internal fun contentDisposition(fileName: String): String {
    val ascii = fileName.map { if (it.code in 0x20..0x7e && it != '"' && it != '\\') it else '_' }.joinToString("")
    val encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20")
    return "${ContentDisposition.Attachment.disposition}; filename=\"$ascii\"; filename*=UTF-8''$encoded"
}

private class ThemeUpload {
    var archive: ByteArray? = null
    var fileName: String? = null
    val fields = mutableMapOf<String, String>()
    var tooLarge = false
    var invalid = false
}

/** Разбирает multipart; `null` — запрос не multipart. Допустимы часть `archive` и поля [allowed]. */
private suspend fun ApplicationCall.readThemeUpload(
    allowed: Set<String>,
    fieldLimit: Int = NAME_FIELD_LIMIT,
): ThemeUpload? {
    val multipart = runCatching { request.contentType().match(ContentType.MultiPart.FormData) }.getOrDefault(false)
    if (!multipart) return null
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
                        result.fileName = part.originalFileName
                    }
                    part is PartData.FormItem && part.name in allowed && part.value.length <= fieldLimit ->
                        result.fields[requireNotNull(part.name)] = part.value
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

private suspend fun ApplicationCall.respondImportFailure(failure: DsFailure) =
    if ((failure as? DsFailure.InvalidRequest)?.code == "THEME_ARCHIVE_TOO_LARGE") {
        archiveTooLarge()
    } else {
        respondFailure(failure)
    }

private suspend fun ApplicationCall.archiveTooLarge() = respond(
    HttpStatusCode.PayloadTooLarge,
    ErrorResponse("THEME_ARCHIVE_TOO_LARGE", message = "Архив темы превышает допустимый размер"),
)

/** Имена тем из поля `tenants`: `null` — поля нет, отказ — не JSON-массив строк. */
private fun selection(json: Json, raw: String?): Result<List<String>?> =
    if (raw == null) {
        Result.success(null)
    } else {
        runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), raw)
        }
    }

private val INVALID_SELECTION =
    DsFailure.InvalidRequest("THEME_ARCHIVE_INVALID", message = "Поле tenants — JSON-массив строк")

private fun String.uuid(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()

private const val ARCHIVE_LIMIT = 8L * 1024 * 1024
private const val NAME_FIELD_LIMIT = 255
private const val TENANTS_FIELD_LIMIT = 64 * 1024

/** Два варианта лимита Ktor: объявленная длина части и потоковый поиск следующей границы. */
fun Throwable.isThemeImportLimitFailure(): Boolean {
    val text = message.orEmpty()
    return this is IOException && (
        text.startsWith("Multipart content length exceeds limit") ||
            text.startsWith("Limit of ") && text.contains("bytes exceeded while searching")
        )
}
