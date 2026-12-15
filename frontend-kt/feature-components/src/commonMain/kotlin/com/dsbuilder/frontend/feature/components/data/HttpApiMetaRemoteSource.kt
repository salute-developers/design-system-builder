package com.dsbuilder.frontend.feature.components.data

import com.dsbuilder.frontend.core.domain.CoreReleaseRef
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.feature.components.application.ApiMetaRemoteSource
import com.dsbuilder.frontend.feature.components.application.ImportApiMetaRemoteCommand
import com.dsbuilder.frontend.feature.components.application.ImportApiMetaRemoteResult
import com.dsbuilder.frontend.feature.components.domain.apimeta.ApiMetaImportReport
import com.dsbuilder.frontend.feature.components.domain.apimeta.ApiMetaManifest
import com.dsbuilder.frontend.feature.components.domain.apimeta.ApiMetaRejection
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.toByteString

/**
 * HTTP adapter загрузки манифеста API-меты через project-scoped backend API.
 */
internal class HttpApiMetaRemoteSource(
    private val httpClientFactory: AuthenticatedHttpClientFactory,
) : ApiMetaRemoteSource {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    override suspend fun import(command: ImportApiMetaRemoteCommand): ImportApiMetaRemoteResult {
        val body = json.encodeToString(
            ApiMetaImportRequest.serializer(),
            command.manifest.toImportRequest(
                command.platform,
                command.source,
                command.dryRun,
                command.coreRelease,
                command.sourceBytes,
                command.channel,
            ),
        )

        val path = "/api/admin/component-config/import-api-meta"
        val client = httpClientFactory.create(command.apiUrl.value, command.credential)

        return when (val response = client.post(path, body)) {
            is AuthenticatedHttpResult.Failure -> ImportApiMetaRemoteResult.Failed(response.message)
            is AuthenticatedHttpResult.Success -> parseReport(response.body)
        }
    }

    /**
     * Разбирает отчёт и отказывает целиком, если тело успешного ответа нечитаемо:
     * частичный отчёт ввёл бы в заблуждение сильнее, чем отказ.
     */
    private fun parseReport(body: String): ImportApiMetaRemoteResult = try {
        ImportApiMetaRemoteResult.Imported(
            json.decodeFromString(ApiMetaImportReportResponse.serializer(), body).toDomain(),
        )
    } catch (exception: IllegalArgumentException) {
        ImportApiMetaRemoteResult.Failed(
            "Error: backend returned a successful status with an unreadable API meta import report: " +
                "${exception.message ?: "unexpected shape"}.",
        )
    }
}

/**
 * Тело запроса `POST /api/admin/component-config/import-api-meta`.
 *
 * @property platform платформа из словаря backend.
 * @property meta метаданные источника.
 * @property dryRun признак импорта без сохранения изменений.
 * @property components компоненты манифеста.
 * @property interactionStates общие состояния генератора платформы; не отправляется, если мета их не сообщает.
 */
@Serializable
internal data class ApiMetaImportRequest(
    val platform: String,
    val meta: ApiMetaImportMeta,
    val dryRun: Boolean,
    val components: List<ApiMetaImportComponent>,
    val interactionStates: List<String>? = null,
    val coreRelease: CoreReleaseRequest? = null,
    val sourceMetaBase64: String? = null,
    val metaSha256: String? = null,
    val channel: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val publicationSource: PreviewPublicationSourceRequest? = null,
)

@Serializable
internal data class CoreReleaseRequest(val libraryId: String, val platform: String, val version: String)

@Serializable
internal data class ApiMetaImportMeta(
    val source: String,
)

@Serializable
internal data class ApiMetaImportComponent(
    val name: String,
    val properties: List<ApiMetaImportProperty>,
    val states: List<String>,
    val dependencies: List<ApiMetaImportDependency> = emptyList(),
    val coreProps: List<ApiMetaImportCoreProp>? = null,
)

/** Проп корня web-компонента ядра в теле запроса. */
@Serializable
internal data class ApiMetaImportCoreProp(val name: String, val kind: String, val values: List<String>? = null)

@Serializable
internal data class ApiMetaImportDependency(val component: String, val type: String = "compose")

@Serializable
internal data class ApiMetaImportProperty(
    val name: String,
    val type: String,
    val platformNames: List<ApiMetaImportAlias>,
    val description: String? = null,
    val componentTargets: List<String> = emptyList(),
    val stateSupport: ApiMetaImportStateSupport? = null,
    val values: List<String>? = null,
    val defaultValue: String? = null,
)

/** Признак поддержки состояний свойства в теле запроса. */
@Serializable
internal data class ApiMetaImportStateSupport(
    val states: List<String>,
    val combinations: Boolean,
)

/** Платформенное имя объектом: объект без `deprecated` явно говорит «не устарело». */
@Serializable
internal data class ApiMetaImportAlias(
    val name: String,
    val deprecated: ApiMetaImportDeprecation? = null,
)

@Serializable
internal data class ApiMetaImportDeprecation(
    val message: String,
)

/**
 * Отчёт импорта в ответе backend. Все поля необязательны и по умолчанию нулевые.
 */
@Serializable
internal data class ApiMetaImportReportResponse(
    val createdComponents: Int = 0,
    val createdProperties: Int = 0,
    val createdStates: Int = 0,
    val createdAliases: Int = 0,
    val unchangedProperties: Int = 0,
    val deprecatedMarked: Int = 0,
    val deprecatedMessageChanged: Int = 0,
    val deprecatedCleared: Int = 0,
    val stateSupportChanged: Int = 0,
    val rejected: List<ApiMetaRejectionResponse> = emptyList(),
    val typeMismatches: List<String> = emptyList(),
    val absent: List<String> = emptyList(),
    val unresolvedStates: List<String> = emptyList(),
    val releaseId: String? = null,
) {
    fun toDomain(): ApiMetaImportReport = ApiMetaImportReport(
        createdComponents = createdComponents,
        createdProperties = createdProperties,
        createdStates = createdStates,
        createdAliases = createdAliases,
        unchangedProperties = unchangedProperties,
        deprecatedMarked = deprecatedMarked,
        deprecatedMessageChanged = deprecatedMessageChanged,
        deprecatedCleared = deprecatedCleared,
        stateSupportChanged = stateSupportChanged,
        rejected = rejected.map { ApiMetaRejection(it.component, it.property, it.reason) },
        typeMismatches = typeMismatches,
        absent = absent,
        unresolvedStates = unresolvedStates,
        releaseId = releaseId,
    )
}

@Serializable
internal data class ApiMetaRejectionResponse(
    val component: String = "",
    val property: String = "",
    val reason: String = "",
)

/** Строит тело запроса импорта по манифесту: общее для импорта меты и публикации плагина. */
internal fun ApiMetaManifest.toImportRequest(
    platform: String,
    source: String,
    dryRun: Boolean,
    release: CoreReleaseRef? = null,
    sourceBytes: ByteArray = byteArrayOf(),
    channel: String? = null,
): ApiMetaImportRequest =
    ApiMetaImportRequest(
        platform = platform,
        channel = channel,
        meta = ApiMetaImportMeta(source = source),
        coreRelease = release?.let { CoreReleaseRequest(it.libraryId, it.platform, it.version) },
        sourceMetaBase64 = sourceBytes.toByteString().base64(),
        metaSha256 = sourceBytes.toByteString().sha256().hex(),
        dryRun = dryRun,
        components = components.map { component ->
            ApiMetaImportComponent(
                name = component.name,
                properties = component.properties.map { property ->
                    ApiMetaImportProperty(
                        name = property.name,
                        type = property.type,
                        platformNames = property.platformNames.map { name ->
                            ApiMetaImportAlias(
                                name = name,
                                deprecated = property.deprecations[name]?.let { ApiMetaImportDeprecation(it.message) },
                            )
                        },
                        description = property.description,
                        stateSupport = property.stateSupport?.let {
                            ApiMetaImportStateSupport(it.states, it.combinations)
                        },
                        componentTargets = property.componentTargets,
                        values = property.values,
                        defaultValue = property.default,
                    )
                },
                states = component.states,
                dependencies = component.dependencies.map { ApiMetaImportDependency(it) },
                coreProps = component.coreProps?.map { ApiMetaImportCoreProp(it.name, it.kind, it.values) },
            )
        },
        interactionStates = interactionStates,
    )
