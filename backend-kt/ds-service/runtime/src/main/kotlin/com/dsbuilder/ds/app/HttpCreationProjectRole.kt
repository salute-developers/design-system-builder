package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.IdempotentResponse
import com.dsbuilder.ds.core.presentation.status
import com.dsbuilder.ds.core.presentation.toErrorResponse
import com.dsbuilder.ds.designsystems.application.CreationProjectRole
import com.dsbuilder.ds.designsystems.application.ProcessCreationUseCase
import com.dsbuilder.ds.designsystems.presentation.DesignSystemResponse
import io.ktor.http.encodeURLPathPart
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.application.log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.ktor.ext.getKoin
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Проверяет актуальное членство через внутренний маршрут автономного projects-service. */
internal class HttpCreationProjectRole(
    private val base: String,
    private val internalKey: String,
) : CreationProjectRole {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    override suspend fun refreshUserRole(
        actor: String,
        project: String,
        admin: Boolean,
        oauthClient: String?,
    ): String? = withContext(Dispatchers.IO) {
        val url = URI.create("$base/internal/projects/${project.encodeURLPathPart()}/access-check")
        val request = HttpRequest.newBuilder(url)
            .timeout(Duration.ofSeconds(5))
            .header("X-Refresh-Actor", "true")
            .header("X-User-Id", actor).header("X-System-Admin", admin.toString())
            .header("X-Internal-Api-Key", internalKey)
            .apply { oauthClient?.let { header("X-Verified-OAuth-Client", it) } }
            .GET().build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString())
        when (response.statusCode()) {
            200 -> {
                check(response.headers().firstValue("X-Actor-Refreshed").orElse("") == "true")
                Json.parseToJsonElement(response.body()).jsonObject
                    .getValue("projectRole").jsonPrimitive.content.lowercase()
            }
            403, 404 -> null
            else -> error("Project access check returned HTTP ${response.statusCode()}")
        }
    }
}

/** Возобновляет подготовку после запуска процесса. */
@Suppress("TooGenericExceptionCaught") // Сбой одной итерации не останавливает восстановление очереди.
internal fun Application.startCreationWorker(json: Json) {
    val operations = getKoin().get<ProcessCreationUseCase>()
    val worker = launch(Dispatchers.IO) {
        while (isActive) {
            val worked = try {
                operations.execute(
                    { json.encodeToString(DesignSystemResponse.serializer(), DesignSystemResponse.from(it)) },
                    { failure ->
                        val response = if (failure == com.dsbuilder.ds.core.application.DsFailure.TechnicalFailure) {
                            com.dsbuilder.ds.core.presentation.ErrorResponse(
                                "CREATION_FAILED",
                                "Не удалось создать дизайн-систему. Повторите создание. Если ошибка повторится, " +
                                    "сообщите администратору название дизайн-системы и время попытки.",
                                "CREATION_FAILED",
                            )
                        } else {
                            failure.toErrorResponse()
                        }
                        IdempotentResponse(failure.status().value, json.encodeToString(response))
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                log.error("Design system creation worker failed", failure)
                false
            }
            if (!worked) delay(1000)
        }
    }
    monitor.subscribe(ApplicationStopping) { worker.cancel() }
}
