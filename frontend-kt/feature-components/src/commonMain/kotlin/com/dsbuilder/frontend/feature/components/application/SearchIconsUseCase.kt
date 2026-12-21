package com.dsbuilder.frontend.feature.components.application

import com.dsbuilder.frontend.core.application.ContextResolver
import com.dsbuilder.frontend.core.application.ProjectApiUrlProvider
import com.dsbuilder.frontend.core.application.ProjectContextFailure
import com.dsbuilder.frontend.core.application.ProjectContextReadResult
import com.dsbuilder.frontend.core.application.RuntimeRequest
import com.dsbuilder.frontend.feature.components.domain.icons.CatalogIcon
import com.dsbuilder.frontend.feature.components.domain.icons.IconCatalog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement

/**
 * Параметры поиска в опубликованном каталоге.
 * @property query фрагмент имени, ключа или синонима.
 * @property projectId явный проект для обращения к шлюзу.
 * @property size размер в пикселях.
 * @property style начертание.
 * @property category категория каталога.
 * @property limit максимальное число иконок.
 */
public data class IconSearchQuery(
    val query: String,
    val projectId: String? = null,
    val size: Int? = null,
    val style: String? = null,
    val category: String? = null,
    val limit: Int = 20,
)

internal fun interface IconCatalogReader {
    suspend fun read(apiUrl: String, projectId: String): CatalogRead
}

internal sealed interface CatalogRead {
    data class Loaded(val catalog: IconCatalog) : CatalogRead
    data class Failed(val error: ComponentReadResult.Failed) : CatalogRead
}

/** Ищет иконки без выбора версии ДС и без передачи учётных данных. */
public class SearchIconsUseCase internal constructor(
    private val context: ContextResolver,
    private val urls: ProjectApiUrlProvider,
    private val reader: IconCatalogReader,
) {
    /** Читает текущий каталог и возвращает подходящие варианты для редактора. */
    public suspend fun execute(query: IconSearchQuery, request: RuntimeRequest): ComponentReadResult {
        val local = if (query.projectId == null) context.resolve(request.context) else null
        if (local is ProjectContextReadResult.Failed) {
            val code = if (local.reason == ProjectContextFailure.NOT_INITIALIZED) {
                ComponentReadErrorCode.CONTEXT_REQUIRED
            } else {
                ComponentReadErrorCode.INVALID_CONTEXT
            }
            return ComponentReadResult.Failed(code, "Provide projectId or a valid designSystem link.")
        }
        val found = local as? ProjectContextReadResult.Found
        val project = query.projectId ?: requireNotNull(found).context.projectId.value
        val url = try {
            urls.resolve(request.apiUrlOverride, found?.projectEnvironment)
        } catch (_: IllegalArgumentException) {
            return ComponentReadResult.Failed(ComponentReadErrorCode.INVALID_CONTEXT, "Check DSBUILDER_API_URL.")
        }
        return search(url.value, project, query)
    }

    private suspend fun search(url: String, project: String, query: IconSearchQuery): ComponentReadResult {
        // Локальный ID не проходит проверку аргументов MCP. Здесь ошибка относится к контексту.
        if (project in setOf(".", "..")) {
            return ComponentReadResult.Failed(ComponentReadErrorCode.INVALID_CONTEXT, "Invalid project ID.")
        }
        return when (val result = reader.read(url, project)) {
            is CatalogRead.Failed -> result.error
            is CatalogRead.Loaded -> result.catalog.results(query)
        }
    }
}

private fun IconCatalog.results(query: IconSearchQuery): ComponentReadResult {
    val matches = search(query.query.trim(), query.size, query.style, query.category)
    val items = matches.take(query.limit).map { icon ->
        icon.match(assetsBaseUrl.orEmpty().trimEnd('/'), query.size)
    }
    return ComponentReadResult.Success(Json.encodeToJsonElement(SearchResponse(matches.size, items)))
}

private fun CatalogIcon.match(base: String, size: Int?): IconMatch {
    val variants = sizes.sorted().filter { size == null || it == size }.map {
        IconVariant(it, "$legacyKey.$it", "$base/$it/$name.svg")
    }
    return IconMatch(name, legacyKey, category, style, aliases, variants)
}

@Serializable
private data class SearchResponse(val total: Int, val items: List<IconMatch>)

@Serializable
private data class IconMatch(
    val name: String,
    val legacyKey: String,
    val category: String?,
    val style: String,
    val aliases: List<String>,
    val variants: List<IconVariant>,
)

@Serializable
private data class IconVariant(val size: Int, val value: String, val svgUrl: String)
