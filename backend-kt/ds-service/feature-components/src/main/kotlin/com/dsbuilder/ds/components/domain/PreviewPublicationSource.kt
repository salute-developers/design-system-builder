package com.dsbuilder.ds.components.domain

/** Источник ZIP, указанный доверенным процессом публикации Compose. */
data class PreviewPublicationSource(
    /** Вид источника CI. */
    val kind: String,
    /** Номер PR в plasma-android. */
    val pullRequestNumber: Int? = null,
    /** Полный SHA исходного коммита PR. */
    val commit: String? = null,
) {
    /** Проверяет заявленный источник против координат Core и коммита манифеста. */
    fun matches(channel: String?, version: String, archiveCommit: String): Boolean = when (kind) {
        "develop" ->
            channel == "dev" && pullRequestNumber == null && commit == null &&
                snapshotVersion(version, archiveCommit, "-dev.$archiveCommit")
        "pull-request" -> channel == "dev" && matchesPullRequest(version, archiveCommit)
        "release" ->
            channel == "stable" && pullRequestNumber == null && commit == null &&
                version.matches(BASE_VERSION) && archiveCommit.matches(FULL_SHA)
        else -> false
    }

    private fun matchesPullRequest(version: String, archiveCommit: String): Boolean =
        pullRequestNumber != null && pullRequestNumber > 0 && commit == archiveCommit &&
            snapshotVersion(version, archiveCommit, "-pr.$pullRequestNumber.$archiveCommit")

    private fun snapshotVersion(version: String, commit: String, suffix: String): Boolean =
        commit.matches(FULL_SHA) && version.endsWith(suffix) && version.removeSuffix(suffix).matches(BASE_VERSION)

    private companion object {
        val BASE_VERSION = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
        val FULL_SHA = Regex("[0-9a-f]{40}")
    }
}
