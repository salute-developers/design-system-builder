package com.dsbuilder.ds.core.application

/** Платформы стартовых компонентов новой ДС.
 * @property compose заполнить стили Compose.
 * @property web заполнить стили Web.
 */
data class SeedPlatforms(
    val compose: Boolean = true,
    val web: Boolean = true,
)
