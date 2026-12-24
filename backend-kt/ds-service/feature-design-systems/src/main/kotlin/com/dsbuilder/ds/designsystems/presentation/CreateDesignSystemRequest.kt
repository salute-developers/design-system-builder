package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.ds.core.application.SeedPlatforms
import kotlinx.serialization.Serializable

/** Legacy-compatible create-design-system payload. */
@Serializable
data class CreateDesignSystemRequest(
    /** Name carried by this contract. */
    val name: String,
    /** Project name carried by this contract. */
    val projectName: String,
    /** Project id carried by this contract. */
    val projectId: String? = null,
    /** Description carried by this contract. */
    val description: String? = null,
    /** Явный выбор релиза Compose для стартовых стилей. */
    val composeCoreReleaseId: String? = null,
    /** Пустой список создаёт ДС без стартовых стилей. */
    val seedPlatforms: List<String> = DEFAULT_PLATFORMS,
) {
    internal fun platforms(): SeedPlatforms? {
        val selected = seedPlatforms.toSet()
        if (selected.size != seedPlatforms.size || !DEFAULT_PLATFORMS.containsAll(selected)) return null
        if (composeCoreReleaseId != null && "compose" !in selected) return null
        return SeedPlatforms("compose" in selected, "web" in selected)
    }
}

private val DEFAULT_PLATFORMS = listOf("compose", "web")
