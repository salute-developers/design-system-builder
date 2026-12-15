package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.authorization.ProjectActorType
import com.dsbuilder.authorization.ProjectPrincipal
import com.dsbuilder.ds.core.application.DsAccessPolicy
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.valueOr

/** Обновляет роль интерактивного пользователя у владельца проектных прав. */
fun interface CreationProjectRole {
    /** Возвращает актуальную роль пользователя в проекте. */
    suspend fun refreshUserRole(actor: String, project: String, admin: Boolean, oauthClient: String?): String?
}

@Suppress("TooGenericExceptionCaught") // Ошибка провайдера доступа отличается от отзыва роли.
internal suspend fun CreationProjectRole.currentContext(
    access: DsAccessPolicy,
    actor: String,
    project: String,
    admin: Boolean,
    oauthClient: String?,
    correlationId: String,
): DsResult<DsRequestContext> {
    val role = try {
        refreshUserRole(actor, project, admin, oauthClient)
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return DsResult.Failure(DsFailure.DependencyUnavailable("project-access"))
    }
    val principal = ProjectPrincipal(ProjectActorType.USER, actor, project, role)
    val context = DsRequestContext(principal, correlationId)
    access.require(context, "design-systems:write").valueOr { return it }
    return DsResult.Success(context)
}
