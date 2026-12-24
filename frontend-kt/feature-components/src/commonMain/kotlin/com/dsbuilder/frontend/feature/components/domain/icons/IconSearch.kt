package com.dsbuilder.frontend.feature.components.domain.icons

/** Порядок выдачи от наиболее точного совпадения к частичному. */
internal enum class IconMatchRank {
    IDENTIFIER,
    ALIAS,
    SUBSTRING,
}

internal data class CatalogIcon(
    val name: String,
    val legacyKey: String,
    val style: String,
    val category: String?,
    val aliases: List<String>,
    val sizes: List<Int>,
) {
    fun rank(text: String): IconMatchRank? {
        val identifiers = listOf(name, legacyKey)
        return when {
            identifiers.any { it.equals(text, ignoreCase = true) } -> IconMatchRank.IDENTIFIER
            aliases.any { it.equals(text, ignoreCase = true) } -> IconMatchRank.ALIAS
            identifiers.any { it.contains(text, ignoreCase = true) } -> IconMatchRank.SUBSTRING
            aliases.any { it.contains(text, ignoreCase = true) } -> IconMatchRank.SUBSTRING
            else -> null
        }
    }
}

internal data class IconCatalog(
    val assetsBaseUrl: String?,
    val icons: List<CatalogIcon>,
) {
    fun search(
        text: String,
        size: Int?,
        style: String?,
        category: String?,
    ): List<CatalogIcon> = icons
        .filter { size == null || size in it.sizes }
        .filter { style == null || style == it.style }
        .filter { category == null || category == it.category }
        .mapNotNull { icon -> icon.rank(text)?.let { it to icon } }
        .sortedWith(compareBy({ it.first }, { it.second.name }))
        .map { it.second }
}
