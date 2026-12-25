package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.SeedPlatforms
import java.util.UUID

/** Validated input for creating a design system. */
data class CreateDesignSystem(
    /** Name carried by this contract. */
    val name: String,
    /** Project name carried by this contract. */
    val projectName: String,
    /** Description carried by this contract. */
    val description: String?,
)

/** Для обеих платформ сохраняем прежнее представление команды, включая явный релиз. */
internal fun CreateDesignSystem.requestBody(platforms: SeedPlatforms, release: UUID? = null): Any {
    val body = release?.let { this to it } ?: this
    return if (platforms == SeedPlatforms()) body else body to platforms
}
