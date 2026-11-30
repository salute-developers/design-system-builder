package com.dsbuilder.frontend.feature.docs.domain

/** Сопоставляет страницы React и дизайна по пути в документации, даже если вертикаль меняет группу или заголовок. */
internal object PathBasedDocsMerger {
    fun merge(
        coreStructure: Structure,
        userStructure: Structure,
        hidePagesByTitle: Boolean = false,
    ): ResolvedDocs {
        val corePaths = pagesByPath(coreStructure.navigation).keys
        // A path override stays at the Core location but inherits subjects from its authored location.
        val userNodes = inheritUserSubjects(userStructure.navigation, null)
        val overrides = pagesByPath(userNodes).filterKeys { it in corePaths }
        val merger = NavigationMerger(overrides, hidePagesByTitle)
        return ResolvedDocs(merger.mergeNodes(coreStructure.navigation, userNodes, emptyList()))
    }

    private fun inheritUserSubjects(nodes: List<NavigationNode>, inherited: List<String>?): List<NavigationNode> =
        nodes.map { node ->
            val subjects = node.subjects ?: inherited
            node.copy(subjects = subjects, items = inheritUserSubjects(node.items, subjects))
        }

    private fun pagesByPath(nodes: List<NavigationNode>): Map<String, NavigationNode> = buildMap {
        fun collect(node: NavigationNode) {
            node.path?.let { path ->
                require(put(path, node) == null) { "Duplicate page path in documentation structure: $path" }
            }
            if (node.hidden != true) node.items.forEach(::collect)
        }
        nodes.forEach(::collect)
    }

    private class NavigationMerger(
        private val overrides: Map<String, NavigationNode>,
        private val hidePagesByTitle: Boolean,
    ) {
        fun mergeNodes(
            coreNodes: List<NavigationNode>,
            userNodes: List<NavigationNode>,
            inheritedSubjects: List<String>,
        ): List<ResolvedNavigationNode> = buildList {
            // Совпавшие по path страницы выводятся в позиции Core, даже если вертикаль
            // изменила их заголовок или поместила в другую группу.
            val additions = userNodes.filter { it.path !in overrides }.toMutableList()
            for (core in coreNodes) {
                val user = overrides[core.path] ?: additions.firstOrNull {
                    it.path == null && it.title == core.title &&
                        (core.path == null || (hidePagesByTitle && it.hidden == true && it.items.isEmpty()))
                }?.also(additions::remove)
                resolve(core, user, inheritedSubjects)?.let(::add)
            }
            additions.mapNotNullTo(this) { resolve(null, it, inheritedSubjects) }
        }

        private fun resolve(
            core: NavigationNode?,
            user: NavigationNode?,
            inheritedSubjects: List<String>,
        ): ResolvedNavigationNode? {
            val node = user ?: requireNotNull(core)
            if (node.hidden == true || (node.hidden == null && core?.hidden == true)) return null
            val subjects = node.subjects ?: core?.subjects ?: inheritedSubjects
            return when {
                core?.path != null && user?.path != null -> buildResolvedMergedLeaf(core, user, subjects)
                node.path != null -> buildResolvedLeaf(node, if (user == null) Source.Core else Source.User, subjects)
                else -> {
                    val children = mergeNodes(core?.items.orEmpty(), user?.items.orEmpty(), subjects)
                    if (children.isEmpty()) null else buildResolvedGroup(node, children, subjects)
                }
            }
        }
    }
}
