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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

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

    @OptIn(ExperimentalTime::class)
    private fun decode(body: String): CatalogRead = try {
        val dto = json.decodeFromString<CatalogDto>(body)
        if (dto.source == null) {
            require(dto.icons.isEmpty())
            require(dto.assetsBaseUrl == null)
        } else {
            Instant.parse(dto.source.loadedAt)
            validateAssetsUrl(requireNotNull(dto.assetsBaseUrl))
        }
        val icons = dto.icons.mapNotNull(::decodeEntry)
        if (dto.icons.isNotEmpty()) require(icons.isNotEmpty())
        CatalogRead.Loaded(
            IconCatalog(
                assetsBaseUrl = dto.assetsBaseUrl,
                icons = icons,
            ),
        )
    } catch (_: IllegalArgumentException) {
        CatalogRead.Failed(
            ComponentReadResult.Failed(ComponentReadErrorCode.BACKEND_UNAVAILABLE, "Invalid icon catalog."),
        )
    }

    private fun decodeEntry(entry: JsonElement): CatalogIcon? = try {
        json.decodeFromJsonElement<CatalogEntryDto>(entry).toIcon()
    } catch (_: IllegalArgumentException) {
        // Несовместимая запись не должна скрывать остальные иконки каталога.
        null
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
    val icons: List<JsonElement>,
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
        require(style.isNotBlank())
        val supportedSizes = IconManifestRules.SIZES.filter { it in sizes }
        require(supportedSizes.isNotEmpty())
        return CatalogIcon(
            name = name,
            legacyKey = legacyKey,
            style = style,
            category = category,
            aliases = aliases,
            sizes = supportedSizes,
        )
    }
}
