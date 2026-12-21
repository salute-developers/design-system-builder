package com.dsbuilder.frontend.feature.components.data

import com.dsbuilder.frontend.core.auth.BackendCredential
import com.dsbuilder.frontend.core.auth.normalizeSessionApiUrl
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.feature.components.application.CatalogRead
import com.dsbuilder.frontend.feature.components.application.ComponentReadErrorCode
import com.dsbuilder.frontend.feature.components.application.ComponentReadResult
import com.dsbuilder.frontend.feature.components.application.IconCatalogReader
import com.dsbuilder.frontend.feature.components.domain.icons.CatalogIcon
import com.dsbuilder.frontend.feature.components.domain.icons.IconCatalog
import com.dsbuilder.frontend.feature.components.domain.icons.IconManifestRules
import io.ktor.http.Url
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal class HttpIconCatalogReader(private val clients: AuthenticatedHttpClientFactory) : IconCatalogReader {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(apiUrl: String, projectId: String): CatalogRead {
        val client = clients.create(apiUrl, BackendCredential.Anonymous)
        val path = "/api/projects/${encodePart(projectId)}/design-systems/catalog/icons"
        return when (val response = client.get(path)) {
            is AuthenticatedHttpResult.Success -> decode(response.body)
            is AuthenticatedHttpResult.Failure -> CatalogRead.Failed(
                response.copy(message = "Failed to read the icon catalog.").toReadError(BackendCredential.Anonymous),
            )
        }
    }

    private fun decode(body: String): CatalogRead = try {
        val dto = json.decodeFromString<CatalogDto>(body)
        if (dto.source == null) {
            require(dto.icons.isEmpty())
            require(dto.assetsBaseUrl == null)
        } else {
            validateAssetsUrl(requireNotNull(dto.assetsBaseUrl))
        }
        CatalogRead.Loaded(IconCatalog(dto.assetsBaseUrl, dto.icons.map { it.toIcon() }))
    } catch (_: IllegalArgumentException) {
        CatalogRead.Failed(
            ComponentReadResult.Failed(ComponentReadErrorCode.BACKEND_UNAVAILABLE, "Invalid icon catalog."),
        )
    }

    private fun validateAssetsUrl(base: String) {
        require(base.none { it.isWhitespace() || it.isISOControl() })
        val authority = base.substringAfter("://").substringBefore('/')
        require(!authority.startsWith(':'))
        val url = requireNotNull(runCatching { Url(normalizeSessionApiUrl(base)) }.getOrNull())
        require(url.host.isNotBlank())
        require(url.port in 1..65535)
    }
}

@Serializable
private data class CatalogDto(
    val source: CatalogSourceDto?,
    val assetsBaseUrl: String?,
    val icons: List<CatalogEntryDto>,
)

@Serializable
private data class CatalogSourceDto(
    @SerialName("package") val packageName: String,
    val version: String,
    val loadedAt: String,
    val loadId: String,
)

@Serializable
private data class CatalogEntryDto(
    val name: String,
    val legacyKey: String,
    val style: String,
    val category: String?,
    val aliases: List<String>,
    val sizes: List<Int>,
) {
    fun toIcon(): CatalogIcon {
        require(IconManifestRules.NAME.matches(name))
        require(legacyKey.isNotBlank())
        require(sizes.isNotEmpty())
        require(IconManifestRules.SIZES.containsAll(sizes))
        require(style in setOf("outline", "outline-bold", "fill", "none"))
        return CatalogIcon(name, legacyKey, style, category, aliases, sizes)
    }
}
