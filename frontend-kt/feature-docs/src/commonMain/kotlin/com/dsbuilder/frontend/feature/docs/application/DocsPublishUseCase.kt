package com.dsbuilder.frontend.feature.docs.application

import com.dsbuilder.frontend.core.application.CredentialProvider
import com.dsbuilder.frontend.core.application.CredentialRequest
import com.dsbuilder.frontend.core.application.CredentialResult
import com.dsbuilder.frontend.core.application.ProjectApiUrlProvider
import com.dsbuilder.frontend.core.application.ProjectContextReadResult
import com.dsbuilder.frontend.core.application.ProjectContextReader
import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.domain.ProjectApiUrl
import com.dsbuilder.frontend.core.domain.ProjectId
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Use case для публикации пакета документации.
 */
public class DocsPublishUseCase internal constructor(
    private val projectContextReader: ProjectContextReader,
    private val credentialProvider: CredentialProvider,
    private val projectApiUrlProvider: ProjectApiUrlProvider,
    private val publisher: DocsHttpClient,
    private val statusReader: DocsJobStatusReader,
) {
    /**
     * Отправляет пакет документации в сервис документации и по умолчанию ждёт итога обработки.
     *
     * @param onAccepted вызывается сразу после приёма, до ожидания: пользователь видит `jobId`, даже
     *   если обработка займёт минуты.
     */
    @Suppress("ReturnCount")
    public suspend fun execute(
        command: DocsPublishCommand,
        onAccepted: (bundleId: String, jobId: String) -> Unit = { _, _ -> },
    ): DocsPublishResult {
        val found = when (
            val result = projectContextReader.requireContext(null, command.designSystemUri)
        ) {
            is ProjectContextReadResult.Found -> result
            is ProjectContextReadResult.Failed -> return DocsPublishResult.Failed(result.message)
        }
        val context = found.context
        val apiUrl = projectApiUrlProvider.resolve(command.apiUrlOverride, found.projectEnvironment)
        val credential = when (
            val result = credentialProvider.resolve(
                CredentialRequest(
                    apiUrl,
                    command.apiKeyOverride,
                    context.credentialEnvName,
                    context.credentialPolicy,
                    found.projectEnvironment,
                ),
            )
        ) {
            is CredentialResult.Selected -> result.credential
            is CredentialResult.Failed -> return DocsPublishResult.Failed(result.message)
        }
        val request = DocsUploadRequest(
            bundlePath = command.bundlePath,
            projectId = context.projectId,
            apiUrl = apiUrl,
            credential = credential,
        )
        val accepted = when (val result = publisher.uploadBundle(request)) {
            is DocsUploadResult.Accepted -> result
            is DocsUploadResult.Failed -> return DocsPublishResult.Failed(result.message)
        }
        if (!command.waitForResult) {
            return DocsPublishResult.Accepted(accepted.bundleId, accepted.jobId, accepted.status)
        }
        onAccepted(accepted.bundleId, accepted.jobId)
        val statusRequest = DocsJobStatusRequest(apiUrl, credential, context.projectId, accepted.jobId)
        val progress = PollProgress()
        return withTimeoutOrNull(command.waitTimeoutSeconds.seconds) {
            poll(accepted, statusRequest, progress)
        } ?: DocsPublishResult.StillProcessing(
            accepted.bundleId,
            accepted.jobId,
            progress.lastStatus,
            command.waitTimeoutSeconds,
        )
    }

    /**
     * Опрашивает статус до терминального. Отказ чтения до первого успешного ответа означает, что
     * статус недоступен этому credential; после — это временный сбой, как `429`/`5xx`.
     */
    private suspend fun poll(
        accepted: DocsUploadResult.Accepted,
        request: DocsJobStatusRequest,
        progress: PollProgress,
    ): DocsPublishResult {
        while (true) {
            when (val read = statusReader.read(request)) {
                is DocsJobStatusRead.Read -> {
                    progress.lastStatus = read.status.status
                    terminalResult(accepted, read.status)?.let { return it }
                }
                is DocsJobStatusRead.Unavailable -> if (progress.lastStatus == null) {
                    return DocsPublishResult.StatusUnavailable(accepted.bundleId, accepted.jobId, read.httpStatus)
                }
                DocsJobStatusRead.TransientFailure -> Unit
            }
            delay(POLL_INTERVAL)
        }
    }

    private fun terminalResult(accepted: DocsUploadResult.Accepted, status: DocsJobStatus): DocsPublishResult? =
        when (status.status) {
            PUBLISHED -> DocsPublishResult.Published(
                accepted.bundleId,
                accepted.jobId,
                status.publicationId,
                status.diagnostics.filter { it.level == WARNING },
            )
            FAILED -> DocsPublishResult.ProcessingFailed(
                accepted.bundleId,
                accepted.jobId,
                status.failure,
                status.diagnostics.filter { it.level != WARNING },
            )
            else -> null
        }

    private class PollProgress {
        var lastStatus: String? = null
    }

    private companion object {
        val POLL_INTERVAL = 2.seconds
        const val PUBLISHED = "published"
        const val FAILED = "failed"
        const val WARNING = "warning"
    }
}

/** Порт чтения статуса задания обработки документации. */
internal fun interface DocsJobStatusReader {
    /** Читает статус задания через project-scoped gateway endpoint. */
    suspend fun read(request: DocsJobStatusRequest): DocsJobStatusRead
}

/** Данные запроса статуса задания. */
internal data class DocsJobStatusRequest(
    val apiUrl: ProjectApiUrl,
    val credential: BackendCredential,
    val projectId: ProjectId,
    val jobId: String,
)

/** Результат чтения статуса задания. */
internal sealed interface DocsJobStatusRead {
    /** Статус прочитан. */
    data class Read(val status: DocsJobStatus) : DocsJobStatusRead

    /** `401`/`403`/`404` или сетевая ошибка: статус недоступен этому credential. */
    data class Unavailable(val httpStatus: Int?) : DocsJobStatusRead

    /** `429`, `5xx` или неразбираемое тело: повторить на следующем шаге. */
    data object TransientFailure : DocsJobStatusRead
}

/** Статус задания обработки. */
internal data class DocsJobStatus(
    val status: String,
    val publicationId: String?,
    val failure: DocsJobFailure?,
    val diagnostics: List<DocsJobDiagnostic>,
)

/**
 * Порт для HTTP-публикации пакета.
 */
internal interface DocsHttpClient {
    /**
     * Загружает tar.gz-пакет через project-scoped gateway endpoint.
     */
    suspend fun uploadBundle(request: DocsUploadRequest): DocsUploadResult
}

/** Данные authenticated upload request. */
internal data class DocsUploadRequest(
    val bundlePath: String,
    val projectId: ProjectId,
    val apiUrl: ProjectApiUrl,
    val credential: BackendCredential,
)

/** Результат gateway upload. */
internal sealed interface DocsUploadResult {
    data class Accepted(val bundleId: String, val jobId: String, val status: String) : DocsUploadResult
    data class Failed(val message: String) : DocsUploadResult
}
