package com.dsbuilder.ds.components.application

import com.dsbuilder.ds.components.domain.PreviewPluginPlatform
import com.dsbuilder.ds.core.application.DsRequestContext

/** Условия доступа CI на конкретном стенде. Subject берётся из проверенного токена Keycloak. */
class PreviewPublicationPolicy(private val subject: String? = null, private val environment: String? = null) {
    /** Разрешает только настроенному издателю отправлять публикации CI. */
    fun permits(platform: PreviewPluginPlatform, context: DsRequestContext, kind: String): Boolean =
        platform == PreviewPluginPlatform.COMPOSE && subject != null &&
            context.composePreviewPublisher && context.principal.actorId == subject && when (environment) {
                "dev" -> kind in setOf("develop", "pull-request", "release")
                "prod" -> kind == "release"
                else -> false
            }
}
