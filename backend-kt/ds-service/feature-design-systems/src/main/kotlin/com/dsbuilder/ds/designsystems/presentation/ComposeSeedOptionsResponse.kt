package com.dsbuilder.ds.designsystems.presentation

import com.dsbuilder.ds.core.application.ComposeSeedPage
import kotlinx.serialization.Serializable

/** Страница проверенных релизов. Курсор продвигается также при отсутствии совпадений. */
@Serializable
internal data class ComposeSeedOptionsResponse(
    val channel: String,
    val releases: List<Release>,
    val nextCursor: String?,
) {
    @Serializable
    data class Release(val id: String, val version: String)

    companion object {
        fun from(
            page: ComposeSeedPage,
        ) = ComposeSeedOptionsResponse(
            page.channel,
            page.releases.map {
                Release(it.id.toString(), it.version)
            },
            page.nextCursor?.toString(),
        )
    }
}
