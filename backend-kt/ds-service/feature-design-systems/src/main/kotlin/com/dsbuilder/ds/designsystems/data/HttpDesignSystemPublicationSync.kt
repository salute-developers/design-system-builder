package com.dsbuilder.ds.designsystems.data

import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.application.DesignSystemPublicationSync
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.net.URI

internal class HttpDesignSystemPublicationSync(
    private val gateway: String,
    private val token: String,
    engine: HttpClientEngine? = null,
) : DesignSystemPublicationSync, AutoCloseable {
    private val client = if (engine == null) HttpClient(CIO, configureClient) else HttpClient(engine, configureClient)

    @Suppress("TooGenericExceptionCaught") // Ошибка шлюза не меняет результат уже зафиксированной публикации.
    override suspend fun notifyPublished(projectId: ProjectId, systemId: DesignSystemId) {
        try {
            val status = withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                val body = SyncRequest(listOf(SyncSystem(projectId.value, systemId.value.toString())))
                client.preparePost(endpoint()) {
                    bearerAuth(token)
                    setBody(TextContent(Json.encodeToString(body), ContentType.Application.Json))
                }.execute { response ->
                    val responseStatus = response.status
                    // Завершаем корутину чтения тела сразу после получения статуса.
                    response.cancel()
                    responseStatus
                }
            }
            when {
                status == null -> warn(projectId, systemId, "timeout")
                !status.isSuccess() -> warn(projectId, systemId, "HTTP ${status.value}")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            warn(projectId, systemId, failure.javaClass.simpleName)
        }
    }

    override fun close() = client.close()

    private fun endpoint(): String {
        val base = URI.create(gateway.trim().trimEnd('/'))
        require(base.scheme == "https" && base.host != null)
        require(base.rawUserInfo == null && base.rawQuery == null && base.rawFragment == null)
        return "$base$SYNC_PATH"
    }

    private fun warn(projectId: ProjectId, systemId: DesignSystemId, reason: String) {
        log.warn(
            "Design system sync failed: projectId={}, systemId={}, reason={}",
            projectId.value,
            systemId.value,
            reason,
        )
    }

    @Serializable
    private data class SyncRequest(val systems: List<SyncSystem>)

    @Serializable
    private data class SyncSystem(val projectId: String, val systemId: String)

    private companion object {
        const val SYNC_PATH = "/api/internal/ds-builder/sync"
        const val REQUEST_TIMEOUT_MS = 2_000L
        val log = LoggerFactory.getLogger(HttpDesignSystemPublicationSync::class.java)
        val configureClient: HttpClientConfig<*>.() -> Unit = {
            expectSuccess = false
            followRedirects = false
        }
    }
}
