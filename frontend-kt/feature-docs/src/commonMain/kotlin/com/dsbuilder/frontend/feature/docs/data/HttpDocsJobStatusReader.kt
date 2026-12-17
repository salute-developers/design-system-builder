package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.feature.docs.application.DocsJobDiagnostic
import com.dsbuilder.frontend.feature.docs.application.DocsJobFailure
import com.dsbuilder.frontend.feature.docs.application.DocsJobStatus
import com.dsbuilder.frontend.feature.docs.application.DocsJobStatusRead
import com.dsbuilder.frontend.feature.docs.application.DocsJobStatusReader
import com.dsbuilder.frontend.feature.docs.application.DocsJobStatusRequest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Читает статус задания обработки через project-scoped gateway endpoint. */
internal class HttpDocsJobStatusReader(
    private val httpClientFactory: AuthenticatedHttpClientFactory,
) : DocsJobStatusReader {
    // Статус содержит и служебные поля (progress, currentStep); новые поля не должны ломать CLI.
    private val json = Json { ignoreUnknownKeys = true }

    @Suppress("TooGenericExceptionCaught")
    override suspend fun read(request: DocsJobStatusRequest): DocsJobStatusRead {
        val path = "/api/projects/${request.projectId.value}/documentation/ingestion-jobs/${request.jobId}"
        val response = try {
            httpClientFactory.create(request.apiUrl.value, request.credential).get(path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return DocsJobStatusRead.Unavailable(null)
        }
        return when (response) {
            is AuthenticatedHttpResult.Success -> decode(response.body)
            is AuthenticatedHttpResult.Failure -> when (response.statusCode) {
                null, UNAUTHORIZED, FORBIDDEN, NOT_FOUND -> DocsJobStatusRead.Unavailable(response.statusCode)
                else -> DocsJobStatusRead.TransientFailure
            }
        }
    }

    private fun decode(body: String): DocsJobStatusRead = try {
        val dto = json.decodeFromString<JobStatusDto>(body)
        DocsJobStatusRead.Read(
            DocsJobStatus(
                status = dto.status,
                publicationId = dto.publicationId,
                failure = dto.failure?.let { DocsJobFailure(it.code, it.message) },
                diagnostics = dto.diagnostics.map { DocsJobDiagnostic(it.level, it.code, it.message, it.path) },
            ),
        )
    } catch (_: SerializationException) {
        DocsJobStatusRead.TransientFailure
    } catch (_: IllegalArgumentException) {
        DocsJobStatusRead.TransientFailure
    }

    private companion object {
        const val UNAUTHORIZED = 401
        const val FORBIDDEN = 403
        const val NOT_FOUND = 404
    }
}

@Serializable
private data class JobStatusDto(
    val status: String,
    val publicationId: String? = null,
    val failure: JobFailureDto? = null,
    val diagnostics: List<JobDiagnosticDto> = emptyList(),
)

@Serializable
private data class JobFailureDto(val code: String, val message: String)

@Serializable
private data class JobDiagnosticDto(
    val level: String,
    val code: String,
    val message: String,
    val path: String? = null,
)
