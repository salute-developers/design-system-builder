package com.dsbuilder.app.presentation

import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentOptionalParameterRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.PathSegmentTailcardRouteSelector
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingNode

/** Публикация preview-плагинов: большие архивы с собственным таймаутом. */
internal val pluginPublishPaths = setOf(
    "/api/admin/compose-preview/plugin-builds",
    "/api/admin/web-preview/plugin-builds",
)

/** Загрузка каталога иконок: манифест с SVG до 32 МиБ, доступна токену пользователя или служебной учётки. */
internal const val ICON_CATALOG_UPLOAD_PATH = "/api/admin/icons/catalog"

private val publicPaths = pluginPublishPaths + setOf(
    "/health", "/ready", "/admin", "/api/projects", "/api/projects/",
    "/api/privacy/analytics/consent", "/api/admin/component-config/import-api-meta", ICON_CATALOG_UPLOAD_PATH,
)

private val publicPrefixes = listOf(
    "/api/settings/personal-access-tokens",
    "/api/projects/",
    "/auth/",
    "/realms/",
    "/resources/",
    "/admin/",
)

/** Проверяет публичную границу до авторизации и выполнения предметного маршрута. */
internal fun publicGatewayPath(path: String): Boolean = path in publicPaths || publicPrefixes.any(path::startsWith)

/** Перебирает зарегистрированные конечные маршруты и запрещает случайную публикацию внутренних API. */
internal fun requirePublicRoutes(root: Route) {
    fun visit(node: RoutingNode, segments: List<String>) {
        val pathSegments = when (val selector = node.selector) {
            is PathSegmentConstantRouteSelector, is PathSegmentParameterRouteSelector,
            is PathSegmentOptionalParameterRouteSelector,
            -> segments + selector.toString()
            is PathSegmentTailcardRouteSelector -> segments + "${selector.prefix}{${selector.name}...}"
            else -> segments
        }
        if (node.children.isEmpty()) {
            val path = "/" + pathSegments.filter(String::isNotEmpty).joinToString("/").trim('/')
            // Единственный wildcard принадлежит ограниченному прокси Keycloak; вход проверяет каждый реальный путь.
            require(path == "/{path...}" || publicGatewayPath(path)) { "Non-public backend route: $path" }
        }
        node.children.forEach { visit(it, pathSegments) }
    }
    visit(root as RoutingNode, emptyList())
}
