package com.dsbuilder.ds.designsystems.application

/** Обновляет роль интерактивного пользователя у владельца проектных прав. */
fun interface CreationProjectRole {
    /** Возвращает актуальную роль пользователя в проекте. */
    suspend fun resolve(actor: String, project: String, admin: Boolean, oauthClient: String?): String?
}
