package com.dsbuilder.ds.themes.presentation.typography

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondSuccess
import com.dsbuilder.ds.themes.application.typography.CreatedTypographyStyle
import com.dsbuilder.ds.themes.application.typography.TypographyBaseRevision
import com.dsbuilder.ds.themes.application.typography.TypographyStyleTokens
import com.dsbuilder.ds.themes.application.typography.TypographyStyleUseCases
import com.dsbuilder.ds.themes.application.typography.UpdateTypographyStyle
import com.dsbuilder.ds.themes.application.typography.UpdatedTypographyStyle
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.typography.TypographyStyleKey
import com.dsbuilder.ds.themes.domain.typography.TypographyVariant
import com.dsbuilder.ds.themes.presentation.repeatableThemeMutation
import com.dsbuilder.ds.themes.presentation.themeRequestBody
import com.dsbuilder.ds.themes.presentation.themeTenantTarget
import com.dsbuilder.ds.themes.presentation.themeUuid
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.util.UUID

/**
 * Регистрирует чтение, изменение, создание, переименование и удаление стилей типографии
 * `/api/design-systems/{designSystemId}/tenants/{tenantId}/typography-styles`, переименование и удаление своих групп
 * `/api/design-systems/{designSystemId}/tenants/{tenantId}/typography-groups/{group}`.
 */
fun Route.typographyStyleRoutes(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    route(dsRoutePath("/api/design-systems/{designSystemId}/tenants/{tenantId}/typography-styles")) {
        typographyReadRoute(evaluator, useCases)
        typographyCreateRoute(evaluator, useCases)
        typographyRenameRoute(evaluator, useCases)
        typographyDeleteRoute(evaluator, useCases)
        typographyUpdateRoute(evaluator, useCases)
    }
    route(dsRoutePath("/api/design-systems/{designSystemId}/tenants/{tenantId}/typography-groups/{group}")) {
        typographyGroupRenameRoute(evaluator, useCases)
        typographyGroupDeleteRoute(evaluator, useCases)
    }
}

private fun Route.typographyReadRoute(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    get {
        val (context, tenantId) = call.themeTenantTarget(evaluator) ?: return@get
        when (val result = useCases.get.execute(context, tenantId)) {
            is DsResult.Success -> call.respondSuccess(result, result.value.toResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

private fun Route.typographyCreateRoute(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    post {
        val (context, tenantId) = call.themeTenantTarget(evaluator) ?: return@post
        val request = call.themeRequestBody<CreateTypographyStyleRequest>() ?: return@post call.respondFailure(BODY)
        val repeatable = call.repeatableThemeMutation(context, request, HttpStatusCode.Created.value) {
                value: CreatedTypographyStyle ->
            value.toResponse()
        }
        val style = TypographyStyleKey(request.group, request.size)
        when (val result = useCases.create.execute(repeatable, tenantId, style)) {
            is DsResult.Success -> call.respondSuccess(result, HttpStatusCode.Created, result.value.toResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

private fun Route.typographyRenameRoute(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    patch("/{tokenId}/name") {
        val (context, tenantId) = call.themeTenantTarget(evaluator) ?: return@patch
        val tokenId = themeUuid(call.parameters["tokenId"]) ?: return@patch call.respondFailure(TOKEN)
        val request = call.themeRequestBody<RenameTypographyStyleRequest>() ?: return@patch call.respondFailure(BODY)
        when (val result = useCases.rename.execute(context, tenantId, tokenId, request.size)) {
            is DsResult.Success -> call.respondSuccess(result, result.value.toResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

private fun Route.typographyDeleteRoute(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    delete("/{tokenId}") {
        val (context, tenantId) = call.themeTenantTarget(evaluator) ?: return@delete
        val tokenId = themeUuid(call.parameters["tokenId"]) ?: return@delete call.respondFailure(TOKEN)
        when (val result = useCases.delete.execute(context, tenantId, tokenId)) {
            is DsResult.Success -> call.respondSuccess(result, result.value.toResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

private fun Route.typographyGroupRenameRoute(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    patch {
        val (context, tenantId) = call.themeTenantTarget(evaluator) ?: return@patch
        val group = call.parameters["group"] ?: return@patch call.respondFailure(BODY)
        val request = call.themeRequestBody<RenameTypographyGroupRequest>() ?: return@patch call.respondFailure(BODY)
        when (val result = useCases.renameGroup.execute(context, tenantId, group, request.name)) {
            is DsResult.Success -> call.respondSuccess(result, result.value.toResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

private fun Route.typographyGroupDeleteRoute(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    delete {
        val (context, tenantId) = call.themeTenantTarget(evaluator) ?: return@delete
        val group = call.parameters["group"] ?: return@delete call.respondFailure(BODY)
        when (val result = useCases.deleteGroup.execute(context, tenantId, group)) {
            is DsResult.Success -> call.respondSuccess(result, result.value.toResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

private fun Route.typographyUpdateRoute(evaluator: PolicyEvaluator, useCases: TypographyStyleUseCases) {
    patch("/{tokenId}") {
        val (context, tenantId) = call.themeTenantTarget(evaluator) ?: return@patch
        val tokenId = themeUuid(call.parameters["tokenId"]) ?: return@patch call.respondFailure(TOKEN)
        val request = call.themeRequestBody<UpdateTypographyStyleRequest>() ?: return@patch call.respondFailure(BODY)
        if (request.baseRevisions.orEmpty().any { it.baseRevision < 0 }) {
            return@patch call.respondFailure(DsFailure.InvalidRequest("invalid_base_revision"))
        }
        val command = request.toCommand() ?: return@patch call.respondFailure(BODY)
        val repeatable = call.repeatableThemeMutation(context, request) { value: UpdatedTypographyStyle ->
            value.toResponse()
        }
        when (val result = useCases.update.execute(repeatable, tenantId, tokenId, command)) {
            is DsResult.Success -> call.respondSuccess(result, result.value.toResponse())
            is DsResult.Failure -> call.respondFailure(result.error)
        }
    }
}

/** Команда изменения или `null`, если начертание, токен или платформа базовой редакции не разобраны. */
@Suppress("ReturnCount")
fun UpdateTypographyStyleRequest.toCommand(): UpdateTypographyStyle? {
    val variants = weights.orEmpty().mapKeys { (name, _) -> TypographyVariant.fromWire(name) ?: return null }
    val bases = baseRevisions.orEmpty().map { item ->
        TypographyBaseRevision(
            tokenId = themeUuid(item.tokenId) ?: return null,
            platform = ThemeTokenPlatform.fromWire(item.platform) ?: return null,
            baseRevision = item.baseRevision,
        )
    }
    val target = platform?.let { ThemeTokenPlatform.fromWire(it) ?: return null }
    return UpdateTypographyStyle(
        platform = target,
        allPlatforms = allPlatforms,
        size = size,
        lineHeight = lineHeight,
        letterSpacing = letterSpacing,
        weights = variants,
        fontFamily = fontFamily,
        baseRevisions = bases,
    )
}

private fun TypographyStyleTokens.toResponse() = TypographyStyleTokensResponse(tokenIds.map(UUID::toString))

// Строковый `message`: клиент показывает его пользователю.
private val TOKEN = DsFailure.InvalidRequest("invalid_id", message = "Некорректный идентификатор токена")
private val BODY = DsFailure.InvalidRequest("invalid_body", message = "Некорректное тело запроса")
