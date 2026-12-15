package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.application.RuntimeResolution
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.core.network.HttpMutationRequest
import com.dsbuilder.frontend.core.network.HttpMutationResult
import com.dsbuilder.frontend.core.network.MutationHttpMethod
import com.dsbuilder.frontend.core.network.encodeEditorId
import com.dsbuilder.frontend.feature.docs.application.DesignDocumentCommand
import com.dsbuilder.frontend.feature.docs.application.DesignDocumentRemoteSource
import com.dsbuilder.frontend.feature.docs.application.DesignDocumentResult
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Адаптирует только адресные операции исходника, не публикации documentation-service. */
internal class HttpDesignDocumentRemoteSource(
    private val clients: AuthenticatedHttpClientFactory,
) : DesignDocumentRemoteSource {
    override suspend fun execute(
        runtime: RuntimeResolution.Resolved,
        command: DesignDocumentCommand,
    ): DesignDocumentResult {
        val root = "/api/projects/${runtime.context.projectId.value.encodeEditorId()}" +
            "/design-systems/${runtime.context.designSystemId.value.encodeEditorId()}/documents/design"
        val client = clients.create(runtime.apiUrl.value, runtime.credential)
        return when (command) {
            is DesignDocumentCommand.Read -> {
                val selector = if (command.versionId != null) {
                    "?versionId=${command.versionId.encodeURLParameter()}"
                } else {
                    val version = command.version ?: runtime.context.selectedVersion
                    version?.let { "?version=${it.encodeURLParameter()}" }.orEmpty()
                }
                when (val response = client.get(root + selector)) {
                    is AuthenticatedHttpResult.Success -> success(response.body)
                    is AuthenticatedHttpResult.Failure -> failure(
                        response.statusCode,
                        null,
                        response.message,
                        response.code,
                    )
                }
            }
            else -> {
                val request = mutation(root, command)
                when (val response = client.mutate(request)) {
                    is HttpMutationResult.OutcomeUnknown -> DesignDocumentResult.Failed(
                        "OUTCOME_UNKNOWN",
                        "Исход записи неизвестен; повторите то же тело с прежним ключом.",
                        mapOf("idempotencyKey" to response.idempotencyKey),
                    )
                    is HttpMutationResult.Response -> if (response.statusCode in 200..299) {
                        success(response.body, request.idempotencyKey)
                    } else {
                        failure(response.statusCode, response.body, "Операция документа отклонена сервером.")
                    }
                }
            }
        }
    }

    private fun mutation(root: String, command: DesignDocumentCommand): HttpMutationRequest = when (command) {
        is DesignDocumentCommand.Create -> HttpMutationRequest(
            MutationHttpMethod.POST,
            root,
            buildJsonObject { put("expectedDraftId", command.expectedDraftId) }.toString(),
            command.idempotencyKey,
        )
        is DesignDocumentCommand.Update -> HttpMutationRequest(
            MutationHttpMethod.PUT,
            root,
            buildJsonObject {
                put("content", command.content)
                put("editToken", command.editToken)
            }.toString(),
            command.idempotencyKey,
        )
        is DesignDocumentCommand.Read -> error("Read is not a mutation")
    }
}

private fun success(body: String, key: String? = null): DesignDocumentResult {
    val data = parseDocumentObject(body)
    val required = listOf("documentId", "name", "content", "versionId", "updatedAt", "updatedBy")
    val valid = data != null && required.all { data[it] is JsonPrimitive && (data[it] as JsonPrimitive).isString } &&
        data.text("name") == "design.md" && (data["readOnly"] as? JsonPrimitive)?.booleanOrNull != null &&
        (data.text("editToken") != null || (data["readOnly"] as? JsonPrimitive)?.booleanOrNull == true)
    return if (valid) {
        DesignDocumentResult.Success(body)
    } else if (key != null) {
        DesignDocumentResult.Failed(
            "OUTCOME_UNKNOWN",
            "Ответ записи повреждён; повторите то же тело с прежним ключом.",
            mapOf("idempotencyKey" to key),
        )
    } else {
        DesignDocumentResult.Failed("BACKEND_UNAVAILABLE", "Сервер вернул некорректный документ.")
    }
}

private fun failure(
    status: Int?,
    body: String?,
    fallback: String,
    backendCode: String? = null,
): DesignDocumentResult.Failed {
    val data = body?.let(::parseDocumentObject)
    val code = backendCode ?: data?.text("code") ?: data?.text("error")?.takeIf { it.matches(Regex("[A-Z_]+")) }
        ?: when (status) {
            401 -> "AUTH_REQUIRED"
            403 -> "FORBIDDEN"
            404 -> "NOT_FOUND"
            400, 422 -> "VALIDATION_FAILED"
            409 -> "CONFLICT"
            else -> "BACKEND_UNAVAILABLE"
        }
    val details = listOf("draftId", "draftRevision").mapNotNull { name -> data?.text(name)?.let { name to it } }.toMap()
    return DesignDocumentResult.Failed(code, data?.text("message")?.take(1000) ?: fallback, details)
}

private fun parseDocumentObject(body: String): JsonObject? = runCatching {
    Json.parseToJsonElement(body) as? JsonObject
}.getOrNull()
private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
