package com.dsbuilder.ai.chat.domain

private val platformAliases = mapOf(
    "ios" to "swiftui",
    "swift" to "swiftui",
    "xml" to "android-view",
    "web" to "react",
)

/** Один ключ публикации для запроса к документации и для ограничения повторов внутри хода. */
fun documentationPlatform(value: String): String {
    val platform = value.trim().lowercase()
    return platformAliases[platform] ?: platform
}
