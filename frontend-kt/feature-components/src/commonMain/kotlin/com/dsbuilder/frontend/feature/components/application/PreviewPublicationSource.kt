package com.dsbuilder.frontend.feature.components.application

import com.dsbuilder.frontend.core.domain.TargetPlatform

/** Реквизиты автоматической поставки Compose preview. */
public data class PreviewPublicationSource(
    /** Вид источника CI. */
    public val kind: String,
    /** Номер PR в plasma-android. */
    public val pullRequestNumber: Int? = null,
    /** Полный SHA исходного коммита PR. */
    public val commit: String? = null,
) {
    internal fun error(platform: TargetPlatform, channel: String, manifestCommit: String?): String? = when {
        platform != TargetPlatform.COMPOSE -> "Error: --source is supported only for Compose preview."
        kind == "pull-request" -> pullRequestError(channel, manifestCommit)
        pullRequestNumber != null || commit != null -> "Error: PR parameters require --source pull-request."
        kind == "develop" && channel == "dev" || kind == "release" && channel == "stable" -> null
        else -> "Error: publication source does not match the Core channel."
    }

    private fun pullRequestError(channel: String, manifestCommit: String?): String? = when {
        channel != "dev" -> "Error: pull-request preview requires --channel dev."
        pullRequestNumber == null || pullRequestNumber <= 0 || commit == null || !commit.matches(FULL_SHA) ->
            "Error: --source pull-request requires a positive --pull-request and full --source-commit SHA."
        commit != manifestCommit -> "Error: --source-commit does not match preview-plugin.json."
        else -> null
    }

    private companion object {
        val FULL_SHA = Regex("[0-9a-f]{40}")
    }
}
