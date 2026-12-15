package com.dsbuilder.frontend.core.network

import com.dsbuilder.frontend.core.auth.BackendCredential
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val TRANSPORT_MESSAGE_LIMIT = 200
private val DENIAL_REASON_FIELDS = listOf("error", "message")

/**
 * Таймаут запроса/сокета для HTTP-клиентов CLI.
 *
 * Импорт и выгрузка пакета — одна транзакция на весь пакет (сотни конфигураций), и дефолтный
 * таймаут движка Ktor (порядка 10-15 секунд) рассчитан на обычные короткие запросы, а не на
 * bulk-операции над рабочей копией. Без явного значения `components push`/`fetch` на пакете
 * из полутора сотен конфигураций может ложно падать таймаутом до того, как backend вообще
 * ответит — независимо от того, валиден пакет или нет.
 */
public const val BULK_REQUEST_TIMEOUT_MILLIS: Long = 300_000

/**
 * Таймаут установления соединения — короче, чем [BULK_REQUEST_TIMEOUT_MILLIS]: если backend
 * недоступен, это должно быть видно быстро, а не после пяти минут ожидания.
 */
public const val CONNECT_TIMEOUT_MILLIS: Long = 15_000

/**
 * Результат authenticated backend request.
 */
public sealed interface AuthenticatedHttpResult {
    /**
     * Backend вернул successful response.
     *
     * @property body response body как text.
     */
    public data class Success(
        public val body: String,
        /** Разрешённые заголовки чтения с именами в нижнем регистре. */
        public val headers: Map<String, String> = emptyMap(),
        /** Повтор разрешённого заголовка делает метаданные неоднозначными. */
        public val readHeadersValid: Boolean = true,
    ) : AuthenticatedHttpResult

    /**
     * Backend вернул user-facing failure без raw secret.
     *
     * @property message deterministic сообщение для CLI output.
     * @property statusCode numeric HTTP status, or null for a transport failure.
     */
    public data class Failure(
        public val message: String,
        public val statusCode: Int? = null,
        /** Безопасный машинный код backend, если он присутствует в ответе. */
        public val code: String? = null,
    ) : AuthenticatedHttpResult
}

/**
 * Файл для authenticated multipart request.
 *
 * @property partName имя multipart part.
 * @property fileName имя отправляемого файла.
 * @property contentType media type файла.
 * @property bytes содержимое файла.
 */
public data class MultipartFile(
    public val partName: String,
    public val fileName: String,
    public val contentType: String,
    public val bytes: ByteArray,
)

/**
 * Нормализованный HTTP response для feature-specific mapping.
 *
 * @property statusCode числовой HTTP status.
 * @property body response body.
 */
public data class AuthenticatedHttpResponse(
    public val statusCode: Int,
    public val body: String,
)

/**
 * Общая authenticated-обертка над HTTP client для project-scoped CLI-запросов.
 */
public interface AuthenticatedHttpClient {
    /**
     * Выполняет GET request относительно resolved API URL и добавляет `Authorization: Bearer <PAT>`.
     */
    public suspend fun get(path: String): AuthenticatedHttpResult

    /**
     * Выполняет POST request с JSON-телом относительно resolved API URL и добавляет
     * `Authorization: Bearer <PAT>`.
     *
     * Ошибки backend отображаются так же, как у чтения.
     */
    public suspend fun post(path: String, body: String): AuthenticatedHttpResult

    /** Выполняет мутацию с сохранением HTTP-статуса и метаданных ответа. */
    public suspend fun mutate(request: HttpMutationRequest): HttpMutationResult =
        error("Mutations are not supported by this client.")

    /**
     * Выполняет POST с JSON-телом и возвращает статус и тело ответа как есть: вызывающий сам отображает коды
     * предметных отказов (например `409`). Параметры запроса задаются в [path].
     */
    public suspend fun postJson(path: String, body: String): AuthenticatedHttpResponse =
        error("JSON POST with a raw response is not supported by this client.")

    /** Выполняет multipart POST с project API key. */
    public suspend fun postMultipart(path: String, file: MultipartFile): AuthenticatedHttpResponse =
        postMultipart(path, listOf(file))

    /** Выполняет multipart POST с несколькими частями; параметры запроса задаются в [path]. */
    public suspend fun postMultipart(path: String, files: List<MultipartFile>): AuthenticatedHttpResponse =
        error("Multipart POST is not supported by this client.")
}

/**
 * Factory для authenticated HTTP client.
 */
public interface AuthenticatedHttpClientFactory {
    /**
     * Создает authenticated client для runtime API URL и legacy project API key call sites.
     */
    public fun create(
        apiUrl: String,
        apiKey: String,
    ): AuthenticatedHttpClient

    /**
     * Создает authenticated client для runtime API URL и выбранного credential.
     */
    public fun create(
        apiUrl: String,
        credential: BackendCredential,
    ): AuthenticatedHttpClient =
        when (credential) {
            BackendCredential.Anonymous -> error("Anonymous credentials are not supported by this legacy client.")
            is BackendCredential.PersonalAccessToken -> create(apiUrl, credential.value)
            is BackendCredential.Bearer -> error("Bearer credentials are not supported by this client.")
            is BackendCredential.ServiceToken -> error("Service tokens are not supported by this client.")
        }
}

/**
 * Ktor-реализация authenticated HTTP client.
 */
public class KtorAuthenticatedHttpClient(
    private val httpClient: HttpClient,
    private val apiUrl: String,
    private val credential: BackendCredential,
) : AuthenticatedHttpClient {
    override suspend fun get(path: String): AuthenticatedHttpResult =
        execute {
            httpClient.get(url(path)) {
                authorizationHeader()
            }
        }

    override suspend fun post(path: String, body: String): AuthenticatedHttpResult =
        execute {
            httpClient.post(url(path)) {
                authorizationHeader()
                contentType(ContentType.Application.Json)
                setBody(body)
            }
        }

    override suspend fun mutate(request: HttpMutationRequest): HttpMutationResult =
        executeMutation(httpClient, url(request.path), credential, request)

    override suspend fun postJson(path: String, body: String): AuthenticatedHttpResponse {
        val response = httpClient.post(url(path)) {
            authorizationHeader()
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        return AuthenticatedHttpResponse(response.status.value, response.bodyAsText())
    }

    override suspend fun postMultipart(path: String, file: MultipartFile): AuthenticatedHttpResponse =
        postMultipart(path, listOf(file))

    override suspend fun postMultipart(path: String, files: List<MultipartFile>): AuthenticatedHttpResponse {
        val response = httpClient.post(url(path)) {
            authorizationHeader()
            setBody(
                MultiPartFormDataContent(
                    formData {
                        files.forEach { file ->
                            append(
                                file.partName,
                                file.bytes,
                                Headers.build {
                                    append(HttpHeaders.ContentType, file.contentType)
                                    append(
                                        HttpHeaders.ContentDisposition,
                                        ContentDisposition.File.withParameter(
                                            ContentDisposition.Parameters.FileName,
                                            file.fileName,
                                        ).toString(),
                                    )
                                },
                            )
                        }
                    },
                ),
            )
        }
        return AuthenticatedHttpResponse(response.status.value, response.bodyAsText())
    }

    /**
     * Транспортные отказы Ktor приходят типами конкретных движков — CIO и Darwin, — у которых нет
     * общего типа Exception (JS fetch может выбросить Error). Без этого перехвата недоступный backend роняет
     * CLI необработанным исключением вместо детерминированного сообщения.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun execute(request: suspend () -> HttpResponse): AuthenticatedHttpResult = try {
        request().toResult()
    } catch (exception: CancellationException) {
        throw exception
    } catch (exception: Throwable) {
        AuthenticatedHttpResult.Failure("Status: failed. ${transportMessage(exception)}")
    }

    /**
     * Движки описывают отказ многострочно и подробно — сообщение Darwin занимает больше килобайта.
     * Для вывода CLI берётся первая строка и ограниченная длина.
     */
    private fun transportMessage(exception: Throwable): String {
        val detail = exception.message
            ?.substringBefore('\n')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(TRANSPORT_MESSAGE_LIMIT)
            ?: return "Backend is unreachable."
        return "Backend is unreachable: $detail"
    }

    private suspend fun HttpResponse.toResult(): AuthenticatedHttpResult = when {
        status.isSuccess() -> AuthenticatedHttpResult.Success(
            bodyAsText(),
            headers.safeEditorHeaders(readMetadataHeaders),
            headers.unambiguousEditorHeaders(readMetadataHeaders),
        )
        status == HttpStatusCode.Unauthorized -> AuthenticatedHttpResult.Failure(
            "Status: unauthorized. Credential is missing or invalid.".withReason(denialReason()),
            status.value,
        )
        status == HttpStatusCode.Forbidden -> AuthenticatedHttpResult.Failure(
            "Status: forbidden. Credential has no access to this project.".withReason(denialReason()),
            status.value,
        )
        status == HttpStatusCode.NotFound -> AuthenticatedHttpResult.Failure(
            "Status: not found. Project or resource was not found.",
            status.value,
            backendErrorCode(),
        )
        else -> AuthenticatedHttpResult.Failure(
            "Status: failed. Backend returned HTTP ${status.value}: ${errorBodySnippet()}",
            status.value,
        )
    }

    private suspend fun HttpResponse.backendErrorCode(): String? {
        val body = bodyAsText()
        return runCatching {
            val data = Json.parseToJsonElement(body) as? JsonObject
            val code = (data?.get("code") as? JsonPrimitive)?.content
            code?.takeIf { it.length <= 80 && it.matches(Regex("[A-Z][A-Z0-9_]+")) }
        }.getOrNull()
    }

    /**
     * Первая строка тела ответа, усечённая до лимита: backend кладёт причину отказа в JSON-поле
     * `message`, и без него CLI печатал только код статуса, теряя ровно ту диагностику, ради
     * которой backend отдаёт тело вообще.
     */
    private suspend fun HttpResponse.errorBodySnippet(): String =
        bodyAsText()
            .substringBefore('\n')
            .trim()
            .takeIf { it.isNotEmpty() }
            ?.take(TRANSPORT_MESSAGE_LIMIT)
            ?: "(empty body)"

    /**
     * Причина отказа из JSON-тела ответа: текстовое поле `error` или `message`.
     *
     * Общий текст про проект не различает причин: `403` бывает из-за чужого проекта, нехватки scope и
     * отсутствия роли системного администратора, и без причины администратор не поймёт, что именно не
     * так. Пустое тело, не JSON и тело без текстового поля (например, `error` с описанием полей
     * валидации) причины не дают, и сообщение остаётся прежним.
     */
    private suspend fun HttpResponse.denialReason(): String? {
        val body = try {
            Json.parseToJsonElement(bodyAsText()) as? JsonObject
        } catch (exception: IllegalArgumentException) {
            null
        }
        return body?.let { DENIAL_REASON_FIELDS.firstNotNullOfOrNull { field -> it.textOf(field) } }
            ?.substringBefore('\n')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(TRANSPORT_MESSAGE_LIMIT)
    }

    private fun JsonObject.textOf(field: String): String? =
        (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun String.withReason(reason: String?): String = if (reason == null) this else "$this Server: $reason"

    private fun url(path: String): String = "${apiUrl.trimEnd('/')}/${path.trimStart('/')}"

    private fun io.ktor.client.request.HttpRequestBuilder.authorizationHeader() {
        credential.authorizationValue()?.let { header(HttpHeaders.Authorization, it) }
    }
}

/**
 * Factory для Ktor-backed authenticated HTTP client.
 */
public class KtorAuthenticatedHttpClientFactory(
    private val httpClientProvider: () -> HttpClient,
) : AuthenticatedHttpClientFactory {
    override fun create(
        apiUrl: String,
        apiKey: String,
    ): AuthenticatedHttpClient = create(apiUrl, BackendCredential.PersonalAccessToken(apiKey))

    override fun create(
        apiUrl: String,
        credential: BackendCredential,
    ): AuthenticatedHttpClient = KtorAuthenticatedHttpClient(
        httpClient = httpClientProvider(),
        apiUrl = apiUrl,
        credential = credential,
    )
}

private val readMetadataHeaders = setOf("x-ds-read-context", "x-ds-page-limit", "x-ds-next-cursor")
