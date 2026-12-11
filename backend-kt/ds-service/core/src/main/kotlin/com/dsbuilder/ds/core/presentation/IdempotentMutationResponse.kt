package com.dsbuilder.ds.core.presentation

import com.dsbuilder.ds.core.application.IdempotentResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondText

/** Воспроизводит исходный ответ; прежний результат без метаданных явно требует сверки данных. */
suspend fun ApplicationCall.respondIdempotentReplay(result: IdempotentResponse) {
    result.creationOperation?.let { creationOperationLocation(it) }
    appendMutationMetadata(result.mutationMetadata)
    if (!result.mutationMetadataCaptured) {
        response.header("X-DS-Mutation-Metadata", "[]")
        response.header("X-DS-Mutation-Metadata-Truncated", "true")
    }
    respondText(result.body, ContentType.Application.Json, HttpStatusCode.fromValue(result.status))
}

/** Относительная ссылка сохраняет префикс проекта при переписывании URL в gateway. */
fun ApplicationCall.creationOperationLocation(id: java.util.UUID) {
    val collection = request.path().substringAfterLast('/')
    response.header(
        "Location",
        listOf(collection, "creation-operations/$id").filter(String::isNotEmpty).joinToString("/"),
    )
}
