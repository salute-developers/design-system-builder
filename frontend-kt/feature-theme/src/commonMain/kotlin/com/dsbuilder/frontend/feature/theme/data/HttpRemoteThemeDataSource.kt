package com.dsbuilder.frontend.feature.theme.data

import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.core.network.ReadBoundary
import com.dsbuilder.frontend.feature.theme.application.RemotePaletteSource
import com.dsbuilder.frontend.feature.theme.application.RemoteTenantThemeCommand
import com.dsbuilder.frontend.feature.theme.application.RemoteThemeCommand
import com.dsbuilder.frontend.feature.theme.application.RemoteThemeDataSource
import com.dsbuilder.frontend.feature.theme.application.RemoteThemeResult
import com.dsbuilder.frontend.feature.theme.domain.PaletteColorSpace
import com.dsbuilder.frontend.feature.theme.domain.PaletteItem
import com.dsbuilder.frontend.feature.theme.domain.PaletteRamp
import com.dsbuilder.frontend.feature.theme.domain.Platform
import com.dsbuilder.frontend.feature.theme.domain.Tenant
import com.dsbuilder.frontend.feature.theme.domain.TenantPalette
import com.dsbuilder.frontend.feature.theme.domain.TenantPaletteGroup
import com.dsbuilder.frontend.feature.theme.domain.Token
import com.dsbuilder.frontend.feature.theme.domain.TokenValue
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * HTTP adapter для загрузки theme data через project-scoped backend API.
 */
internal class HttpRemoteThemeDataSource(
    private val httpClientFactory: AuthenticatedHttpClientFactory,
) : RemoteThemeDataSource, RemotePaletteSource {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    override suspend fun fetchTenants(command: RemoteThemeCommand): RemoteThemeResult<List<Tenant>> {
        val client = httpClientFactory.create(command.apiUrl.value, command.credential)
        return getDecoded(
            result = client.get(
                "/api/projects/${command.context.projectId.value}/design-systems/" +
                    "${command.context.designSystemId.value}/tenants" +
                    boundaryQuery(command.context.selectedVersion, command.readContext),
            ),
            decode = ::decodeTenants,
            parseFailureMessage = "Error: Cannot parse tenants response.",
            expectedSystem = command.context.designSystemId.value,
            credential = command.credential,
            expectedReadContext = command.readContext,
            expectedVersion = command.context.selectedVersion,
        )
    }

    override suspend fun fetchTokens(command: RemoteThemeCommand): RemoteThemeResult<List<Token>> {
        val client = httpClientFactory.create(command.apiUrl.value, command.credential)
        return getDecoded(
            result = client.get(
                "/api/projects/${command.context.projectId.value}/design-systems/" +
                    "${command.context.designSystemId.value}/tokens" +
                    boundaryQuery(command.context.selectedVersion, command.readContext),
            ),
            decode = ::decodeTokens,
            parseFailureMessage = "Error: Cannot parse tokens response.",
            expectedSystem = command.context.designSystemId.value,
            credential = command.credential,
            expectedReadContext = command.readContext,
            expectedVersion = command.context.selectedVersion,
        )
    }

    override suspend fun fetchPalette(command: RemoteThemeCommand): RemoteThemeResult<List<PaletteItem>> {
        val client = httpClientFactory.create(command.apiUrl.value, command.credential)
        return getDecoded(
            result = client.get(
                "/api/projects/${command.context.projectId.value}/design-systems/" +
                    "${command.context.designSystemId.value}/palette" +
                    boundaryQuery(command.context.selectedVersion, command.readContext),
            ),
            decode = ::decodePalette,
            parseFailureMessage = "Error: Cannot parse palette response.",
            expectedSystem = command.context.designSystemId.value,
            credential = command.credential,
            expectedReadContext = command.readContext,
            expectedVersion = command.context.selectedVersion,
        )
    }

    /**
     * Общий каталог палитры стенда целиком. Каталог не версионируется и не привязан к ДС: ответ не несёт
     * `X-DS-Read-Context`, поэтому граница чтения не передаётся и не проверяется.
     */
    override suspend fun fetchBasePalette(
        command: RemoteThemeCommand,
        colorSpace: PaletteColorSpace,
    ): RemoteThemeResult<List<PaletteItem>> {
        val client = httpClientFactory.create(command.apiUrl.value, command.credential)
        // HEX — без параметра: ответ прежний и у серверов, которые параметра не знают.
        val query = if (colorSpace == PaletteColorSpace.HEX) "" else "?colorSpace=${colorSpace.wireValue}"
        return when (
            val result = client.get(
                "/api/projects/${command.context.projectId.value}/design-systems/catalog/palette$query",
            )
        ) {
            is AuthenticatedHttpResult.Success -> decodePalette(result.body)
                ?.let { RemoteThemeResult.Success(it) }
                ?: RemoteThemeResult.Failed("Error: Cannot parse palette catalog response.")
            is AuthenticatedHttpResult.Failure -> RemoteThemeResult.Failed(
                result.message,
                statusCode = result.statusCode,
            )
        }
    }

    override suspend fun fetchTenantPalette(command: RemoteTenantThemeCommand): RemoteThemeResult<TenantPalette> {
        val client = httpClientFactory.create(command.apiUrl.value, command.credential)
        return getDecoded(
            result = client.get(
                "/api/projects/${command.context.projectId.value}/design-systems/" +
                    "${command.context.designSystemId.value}/tenants/${command.tenantId}/palette" +
                    boundaryQuery(command.context.selectedVersion, command.readContext),
            ),
            decode = ::decodeTenantPalette,
            parseFailureMessage = "Error: Cannot parse palette response for tenant `${command.tenantId}`.",
            expectedSystem = command.context.designSystemId.value,
            credential = command.credential,
            expectedReadContext = command.readContext,
            expectedVersion = command.context.selectedVersion,
        )
    }

    override suspend fun fetchTokenValues(command: RemoteTenantThemeCommand): RemoteThemeResult<List<TokenValue>> {
        val client = httpClientFactory.create(command.apiUrl.value, command.credential)
        return getDecoded(
            result = client.get(
                // Цвета по палитре темы: ds-service заменяет ссылки на HEX с учётом групп палитры темы.
                "/api/projects/${command.context.projectId.value}/design-systems/" +
                    "${command.context.designSystemId.value}/tenants/${command.tenantId}/token-values" +
                    boundaryQuery(command.context.selectedVersion, command.readContext),
            ),
            decode = ::decodeTokenValues,
            parseFailureMessage = "Error: Cannot parse token values response for tenant `${command.tenantId}`.",
            expectedSystem = command.context.designSystemId.value,
            credential = command.credential,
            expectedReadContext = command.readContext,
            expectedVersion = command.context.selectedVersion,
        )
    }

    private fun <T> getDecoded(
        result: AuthenticatedHttpResult,
        decode: (String) -> T?,
        parseFailureMessage: String,
        expectedSystem: String,
        credential: BackendCredential,
        expectedReadContext: String?,
        expectedVersion: String?,
    ): RemoteThemeResult<T> = when (result) {
        is AuthenticatedHttpResult.Success -> {
            val raw = result.headers["x-ds-read-context"]
            if (!ReadBoundary.validates(
                    raw,
                    expectedSystem,
                    expectedVersion,
                    expectedReadContext,
                    required = credential == BackendCredential.Anonymous,
                    headersValid = result.readHeadersValid,
                )
            ) {
                RemoteThemeResult.Failed("Error: invalid or changed DS read context.")
            } else {
                decode(result.body)?.let { RemoteThemeResult.Success(it, raw) }
                    ?: RemoteThemeResult.Failed(parseFailureMessage)
            }
        }
        is AuthenticatedHttpResult.Failure -> RemoteThemeResult.Failed(
            if (result.statusCode == 404 && credential == BackendCredential.Anonymous) {
                "Check the link. If access requires authentication, run dsbuilder auth login."
            } else {
                result.message
            },
            statusCode = result.statusCode,
        )
    }

    private fun decodeTenants(body: String): List<Tenant>? =
        decodeList(body, TenantResponse.serializer())?.map { it.toDomain() }

    private fun decodeTokens(body: String): List<Token>? =
        decodeList(body, TokenResponse.serializer())?.map { it.toDomain() }

    private fun decodePalette(body: String): List<PaletteItem>? =
        decodeList(body, PaletteItemResponse.serializer())?.map { it.toDomain() }

    private fun decodeTenantPalette(body: String): TenantPalette? =
        try {
            json.decodeFromString(TenantPaletteResponse.serializer(), body).toDomain()
        } catch (exception: IllegalArgumentException) {
            null
        }

    private fun decodeTokenValues(body: String): List<TokenValue>? =
        try {
            if (body.isBlank()) {
                emptyList()
            } else {
                decodeList(body, TokenValueResponse.serializer())?.map { it.toDomain() }
            }
        } catch (exception: IllegalArgumentException) {
            null
        }

    private fun <T> decodeList(
        body: String,
        serializer: KSerializer<T>,
    ): List<T>? =
        try {
            json.decodeFromString(ListSerializer(serializer), body)
        } catch (exception: IllegalArgumentException) {
            null
        }
}

@Serializable
private data class TenantResponse(
    val id: String,
    val designSystemId: String,
    val name: String,
    val description: String?,
    val createdAt: String,
    val updatedAt: String,
) {
    fun toDomain(): Tenant = Tenant(
        id = id,
        designSystemId = designSystemId,
        name = name,
        description = description,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

@Serializable
private data class TokenResponse(
    val id: String,
    val designSystemId: String,
    val name: String,
    val type: String,
    val displayName: String?,
    val description: String?,
    val enabled: Boolean,
    val createdAt: String,
    val updatedAt: String,
) {
    fun toDomain(): Token = Token(
        id = id,
        designSystemId = designSystemId,
        name = name,
        type = type,
        displayName = displayName ?: name,
        description = description.orEmpty(),
        enabled = enabled,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

@Serializable
private data class PaletteItemResponse(
    val id: String,
    val type: String,
    val shade: String,
    val saturation: Int,
    val value: String,
    val createdAt: String,
    val updatedAt: String,
) {
    fun toDomain(): PaletteItem = PaletteItem(
        id = id,
        type = type,
        shade = shade,
        saturation = saturation,
        value = value,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )
}

/** Поля `ThemePalette`, нужные для `colors.json`; остальные поля ответа игнорируются. */
@Serializable
private data class TenantPaletteResponse(
    val groups: List<PaletteGroupResponse>,
    val template: List<PaletteTemplateRampResponse>,
) {
    fun toDomain(): TenantPalette = TenantPalette(
        groups = groups.map { group ->
            TenantPaletteGroup(
                systemKey = group.systemKey.takeIf { group.kind == "system" },
                label = group.label,
                ramps = group.ramps.map { ramp ->
                    PaletteRamp(ramp.slot.type, ramp.slot.shade, ramp.steps.associate { it.step to it.value })
                },
            )
        },
        template = template.map { ramp ->
            PaletteRamp(ramp.type, ramp.shade, ramp.steps.associate { it.step to it.value })
        },
    )
}

@Serializable
private data class PaletteGroupResponse(
    val kind: String,
    val systemKey: String? = null,
    val label: String,
    val ramps: List<PaletteGroupRampResponse>,
)

@Serializable
private data class PaletteGroupRampResponse(
    val slot: PaletteSlotResponse,
    val steps: List<PaletteStepResponse>,
)

@Serializable
private data class PaletteSlotResponse(
    val type: String,
    val shade: String,
)

@Serializable
private data class PaletteTemplateRampResponse(
    val type: String,
    val shade: String,
    val steps: List<PaletteStepResponse>,
)

@Serializable
private data class PaletteStepResponse(
    val step: Int,
    val value: String,
)

@Serializable
private data class TokenValueResponse(
    val id: String,
    val tokenId: String,
    val tenantId: String,
    val paletteId: String?,
    val platform: String,
    val mode: String?,
    val value: List<JsonElement>?,
    val createdAt: String,
    val updatedAt: String,
    /** Исходная ссылка на палитру, если `value` вычислен по палитре темы; только для диагностики. */
    val paletteRef: String? = null,
) {
    fun toDomain(): TokenValue {
        val domainPlatform = Platform.from(platform)
            ?: throw IllegalArgumentException("Unsupported platform `$platform`.")
        return TokenValue(
            id = id,
            tokenId = tokenId,
            tenantId = tenantId,
            paletteId = paletteId,
            platform = domainPlatform,
            mode = mode,
            value = value,
            createdAt = createdAt,
            updatedAt = updatedAt,
        )
    }
}

private fun boundaryQuery(version: String?, readContext: String?): String =
    ReadBoundary.parse(readContext)?.query()
        ?: version?.let { "?version=$it" }.orEmpty()
