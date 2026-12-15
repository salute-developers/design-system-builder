package com.dsbuilder.ds.themes.presentation.colortokens

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.presentation.dsPathDesignSystemId
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.themes.application.colortokens.GetColorTokenUsagesUseCase
import com.dsbuilder.ds.themes.domain.colortokens.ColorTokenFamily
import io.ktor.http.Parameters
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable
import java.util.UUID

/** Регистрирует чтение ссылок компонентов перед удалением цветового токена, состояния или группы. */
fun Route.colorTokenUsagesRoute(evaluator: PolicyEvaluator, usages: GetColorTokenUsagesUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/color-token-usages")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        val system = uuid(call.dsPathDesignSystemId())
            ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_design_system_id"))
        val target = call.request.queryParameters.target()
            ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_color_token_target"))
        when (val result = usages.execute(context, system, target)) {
            is DsResult.Success -> call.respondSuccess(result, ColorTokenUsagesResponse(result.value))
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

private fun Parameters.target(): GetColorTokenUsagesUseCase.Target? {
    val token = get("tokenId")
    val group = get("groupId")
    val state = get("state")
    return when {
        group != null && token == null && state == null -> uuid(group)?.let(GetColorTokenUsagesUseCase.Target::Group)
        token != null && group == null && (state == null || state in ColorTokenFamily.STATES) ->
            uuid(token)?.let { GetColorTokenUsagesUseCase.Target.Family(it, state) }
        else -> null
    }
}

private fun uuid(value: String?): UUID? = value?.let { runCatching { UUID.fromString(it) }.getOrNull() }

@Serializable
private data class ColorTokenUsagesResponse(val components: List<String>)
