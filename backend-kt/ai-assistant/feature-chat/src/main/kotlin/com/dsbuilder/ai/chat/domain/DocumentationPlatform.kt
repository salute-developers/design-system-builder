package com.dsbuilder.ai.chat.domain

/** Один ключ публикации для запроса к документации и для ограничения повторов внутри хода. */
fun documentationPlatform(value: String): String = when (val platform = value.trim().lowercase()) {
    "ios", "swift" -> "swiftui"
    "xml" -> "android-view"
    "web" -> "react"
    else -> platform
}
