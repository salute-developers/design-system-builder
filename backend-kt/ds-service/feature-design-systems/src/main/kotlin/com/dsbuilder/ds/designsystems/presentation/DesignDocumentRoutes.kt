package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.presentation.ErrorResponse
import com.dsbuilder.ds.core.presentation.dsPathDesignSystemId
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.repeatableMutation
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondResult
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.designsystems.application.CreateDesignDocument
import com.dsbuilder.ds.designsystems.application.CreateDesignDocumentUseCase
import com.dsbuilder.ds.designsystems.application.DesignDocumentCreation
import com.dsbuilder.ds.designsystems.application.ReadDesignDocumentUseCase
import com.dsbuilder.ds.designsystems.application.SaveDesignDocument
import com.dsbuilder.ds.designsystems.application.SaveDesignDocumentUseCase
import com.dsbuilder.ds.designsystems.domain.DesignDocument
import com.dsbuilder.ds.designsystems.domain.DesignDocumentEditToken
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.serialization.json.Json
import java.util.UUID

/** Адресные проектные операции документа; в гостевой каталог чтения не включаются. */
fun Route.designDocumentRoutes(
    evaluator: PolicyEvaluator,
    read: ReadDesignDocumentUseCase,
    create: CreateDesignDocumentUseCase,
    save: SaveDesignDocumentUseCase,
    json: Json,
) {
    route(dsRoutePath("/api/design-systems/{designSystemId}/documents/design")) {
        get { call.readDesignDocument(evaluator, read) }
        post { call.createDesignDocument(evaluator, create, json) }
        put { call.saveDesignDocument(evaluator, save, json) }
    }
}

private suspend fun ApplicationCall.readDesignDocument(evaluator: PolicyEvaluator, read: ReadDesignDocumentUseCase) {
    val context = modelRequestContext(evaluator) ?: return
    val id = dsPathDesignSystemId()?.uuid()
        ?: return respondFailure(DsFailure.InvalidRequest("invalid_id"))
    when (val result = read.execute(context, id)) {
        is DsResult.Success -> {
            val document = result.value
            if (document == null) {
                respond(HttpStatusCode.NotFound, ErrorResponse("Документ не найден", code = "DOCUMENT_NOT_FOUND"))
            } else {
                respondSuccess(result, DesignDocumentResponse.from(document))
            }
        }
        is DsResult.Failure -> respondFailure(result.error)
    }
}

private suspend fun ApplicationCall.createDesignDocument(
    evaluator: PolicyEvaluator,
    create: CreateDesignDocumentUseCase,
    json: Json,
) {
    val context = modelRequestContext(evaluator) ?: return
    val id = dsPathDesignSystemId()?.uuid()
        ?: return respondFailure(DsFailure.InvalidRequest("invalid_id"))
    val body = receive<CreateDesignDocumentRequest>()
    val draftId = body.expectedDraftId.uuid()
        ?: return respondFailure(DsFailure.InvalidRequest("invalid_expected_draft_id"))
    val mutation = repeatableMutation<DesignDocumentCreation, DesignDocumentResponse>(
        context,
        body,
        201,
        json,
    ) {
        DesignDocumentResponse.from(it.document)
    }
    when (val result = create.execute(mutation, CreateDesignDocument(id, draftId))) {
        is DsResult.Success -> respondSuccess(
            result,
            if (result.value.created) HttpStatusCode.Created else HttpStatusCode.OK,
            DesignDocumentResponse.from(result.value.document),
        )
        is DsResult.Failure -> respondFailure(result.error)
    }
}

private suspend fun ApplicationCall.saveDesignDocument(
    evaluator: PolicyEvaluator,
    save: SaveDesignDocumentUseCase,
    json: Json,
) {
    val context = modelRequestContext(evaluator) ?: return
    val id = dsPathDesignSystemId()?.uuid()
        ?: return respondFailure(DsFailure.InvalidRequest("invalid_id"))
    val body = receive<SaveDesignDocumentRequest>()
    val token = DesignDocumentEditToken.parse(body.editToken)
        ?: return respondFailure(DsFailure.InvalidRequest("INVALID_EDIT_TOKEN"))
    val mutation = repeatableMutation<DesignDocument, DesignDocumentResponse>(context, body, json = json) {
        DesignDocumentResponse.from(it)
    }
    respondResult(
        save.execute(mutation, SaveDesignDocument(id, body.content, token)),
        transform = DesignDocumentResponse::from,
    )
}

private fun String.uuid(): UUID? = runCatching { UUID.fromString(this) }.getOrNull()
