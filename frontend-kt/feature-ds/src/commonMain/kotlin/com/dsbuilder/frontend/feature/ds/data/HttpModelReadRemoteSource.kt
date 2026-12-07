package com.dsbuilder.frontend.feature.ds.data

import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.feature.ds.application.ModelReadCommand
import com.dsbuilder.frontend.feature.ds.application.ModelReadOperation
import com.dsbuilder.frontend.feature.ds.application.ModelReadRemoteSource
import com.dsbuilder.frontend.feature.ds.application.ModelReadResult
import com.dsbuilder.frontend.feature.ds.application.ModelReadRuntime

/** Читает модель через транспорт с выбранными credentials. */
internal class HttpModelReadRemoteSource(private val clients: AuthenticatedHttpClientFactory) : ModelReadRemoteSource {
    override suspend fun read(runtime: ModelReadRuntime, command: ModelReadCommand): ModelReadResult {
        val request = ModelReadHttpRequest.create(
            runtime.context.projectId.value,
            runtime.context.designSystemId.value,
            command,
        )
        return when (val response = clients.create(runtime.apiUrl, runtime.credential).get(request.url)) {
            is AuthenticatedHttpResult.Failure -> if (
                response.statusCode == 409 && command.operation == ModelReadOperation.CHANGES
            ) {
                ModelReadResult.Failed("JOURNAL_SNAPSHOT_STALE", "Journal changed. Restart from its first page.")
            } else {
                modelReadFailure(response.statusCode, runtime.credential)
            }
            is AuthenticatedHttpResult.Success -> ModelReadResponseDecoder.decode(
                response,
                command,
                request.paged,
                request.limit,
            )
        }
    }
}

internal fun modelReadFailure(
    status: Int?,
    credential: BackendCredential,
): ModelReadResult.Failed = ModelReadResult.Failed(
    when (status) {
        400 -> "INVALID_QUERY"
        401 -> if (credential is BackendCredential.PersonalAccessToken) "PAT_INVALID" else "AUTH_REQUIRED"
        403 -> "FORBIDDEN"
        404 -> "NOT_FOUND"
        else -> "BACKEND_UNAVAILABLE"
    },
    if (status == 401 && credential is BackendCredential.PersonalAccessToken) {
        "PAT is invalid or expired (HTTP 401)."
    } else if (status == 401) {
        "Authentication required (HTTP 401). Run dsbuilder auth login and retry."
    } else if (status == 404 && credential == BackendCredential.Anonymous) {
        "Check the link. If access requires authentication, run dsbuilder auth login."
    } else {
        "Model read failed${status?.let { " (HTTP $it)" }.orEmpty()}."
    },
)
