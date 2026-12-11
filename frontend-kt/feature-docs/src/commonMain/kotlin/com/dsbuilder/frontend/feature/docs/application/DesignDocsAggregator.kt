package com.dsbuilder.frontend.feature.docs.application

/** Подготавливает дерево документации дизайна из общего слоя и дополнений вертикали. */
internal fun interface DesignDocsAggregator {
    suspend fun aggregate(request: DesignDocsRequest): DocsAggregationResult
}

internal data class DesignDocsRequest(
    val coreDir: String?,
    val layerDir: String?,
    val artifactVersion: String?,
)
