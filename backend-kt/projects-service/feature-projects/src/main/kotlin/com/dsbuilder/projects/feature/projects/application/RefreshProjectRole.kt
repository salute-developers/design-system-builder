package com.dsbuilder.projects.feature.projects.application

import com.dsbuilder.projects.feature.projects.application.port.IdentityUserLookup

/** Перепроверяет действующую учётную запись и роль для фоновой операции без токена пользователя. */
class RefreshProjectRole internal constructor(
    private val users: IdentityUserLookup,
    private val authorization: ProjectAuthorization,
) {
    /** Учитывает отзыв роли и блокировку пользователя после постановки операции в очередь. */
    suspend fun roleForActiveUser(
        userId: String,
        projectId: String,
        initiallyAdmin: Boolean,
        oauthClient: String?,
    ): String? {
        val admin = users.activeAdmin(userId, initiallyAdmin, oauthClient) ?: return null
        return authorization.role(userId, projectId, admin)
    }
}
