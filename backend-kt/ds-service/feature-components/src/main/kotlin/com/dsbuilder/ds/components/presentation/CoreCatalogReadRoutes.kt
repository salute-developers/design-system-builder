package com.dsbuilder.ds.components.presentation

import com.dsbuilder.authorization.PolicyEvaluator
import com.dsbuilder.ds.components.application.GetComponentUseCase
import com.dsbuilder.ds.components.application.ListComponentDependenciesUseCase
import com.dsbuilder.ds.components.application.ListPropertiesUseCase
import com.dsbuilder.ds.components.application.ListPropertyPlatformParamsUseCase
import com.dsbuilder.ds.components.application.ListStatesUseCase
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.presentation.dsRoutePath
import com.dsbuilder.ds.core.presentation.modelRequestContext
import com.dsbuilder.ds.core.presentation.respondFailure
import com.dsbuilder.ds.core.presentation.respondResult
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/** Читает описание API в выбранной границе ДС, сохраняя глобальный catalog отдельно. */
fun Route.coreComponentReadRoutes(evaluator: PolicyEvaluator, useCase: GetComponentUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/components/{id}")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        val id = call.parameters["id"].toUuidOrNull()
            ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_id"))
        call.respondResult(useCase.execute(context, id), transform = ComponentResponse::from)
    }
}

/** Читает описание API в выбранной границе ДС, сохраняя глобальный catalog отдельно. */
fun Route.corePropertyReadRoutes(evaluator: PolicyEvaluator, useCase: ListPropertiesUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/properties")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        call.respondResult(useCase.execute(context)) { value ->
            value.map(ComponentPropertySummaryResponse::from)
        }
    }
}

/** Читает описание API в выбранной границе ДС, сохраняя глобальный catalog отдельно. */
fun Route.corePlatformParamReadRoutes(evaluator: PolicyEvaluator, useCase: ListPropertyPlatformParamsUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/property-platform-params")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        call.respondResult(useCase.execute(context)) { value ->
            value.map(PropertyPlatformParamResponse::from)
        }
    }
}

/** Читает описание API в выбранной границе ДС, сохраняя глобальный catalog отдельно. */
fun Route.coreDependencyReadRoutes(evaluator: PolicyEvaluator, useCase: ListComponentDependenciesUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/component-deps")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        call.respondResult(useCase.execute(context)) { value ->
            value.map(ComponentDependencyResponse::from)
        }
    }
}

/** Читает описание API в выбранной границе ДС, сохраняя глобальный catalog отдельно. */
fun Route.coreStateReadRoutes(evaluator: PolicyEvaluator, useCase: ListStatesUseCase) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/states")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        val raw = call.request.queryParameters["componentId"]
        val componentId = if (raw == null || raw == "null") {
            null
        } else {
            raw.toUuidOrNull()
                ?: return@get call.respondFailure(DsFailure.InvalidRequest("invalid_component_id"))
        }
        call.respondResult(useCase.execute(context, componentId, raw != null)) { value ->
            value.map(ComponentStateResponse::from)
        }
    }
}

/** Каталог добавления принадлежит выбранному Core, даже если компонент ещё нигде не привязан. */
fun Route.coreComponentCatalogRoutes(
    evaluator: PolicyEvaluator,
    useCase: com.dsbuilder.ds.components.application.ListComponentsUseCase,
) {
    get(dsRoutePath("/api/design-systems/{designSystemId}/catalog/components")) {
        val context = call.modelRequestContext(evaluator) ?: return@get
        call.respondResult(useCase.execute(context)) { value ->
            value.map(ComponentResponse::from)
        }
    }
}
