package com.dsbuilder.frontend.feature.docs.domain

/**
 * Движок слияния Core и пользовательской навигации.
 *
 * Принимает два дерева навигации от платформенного агрегатора:
 * полное Core-дерево и подмножество пользовательских изменений.
 *
 * Результат — разрешённое дерево с resolved navigation, subjects
 * (после наследования) и contentRefs.
 */
public object MergeEngine {

    /**
     * Сливает Core и User структуры навигации в единое дерево.
     *
     * Алгоритм:
     * 1. Проходим по дереву coreNavigation.
     * 2. Для каждого leaf (страница с path) ищем соответствующий leaf в userNavigation.
     * 3. Если path совпадает — объединяем контент по правилу merge (append/prepend/replace).
     * 4. Если path отсутствует в Core — добавляем User страницу как новую.
     * 5. Если hidden = true для User страницы — исключаем её из результата.
     * 6. Группы объединяются по положению в дереве и совпадающим заголовкам.
     *
     * @param coreStructure полная Core структура от агрегатора.
     * @param userStructure пользовательские изменения от агрегатора.
     * @return resolved docs с объединённым деревом.
     */
    public fun merge(
        coreStructure: Structure,
        userStructure: Structure,
    ): ResolvedDocs {
        return merge(coreStructure, userStructure, allowLegacyTitleMatch = true)
    }

    internal fun merge(
        coreStructure: Structure,
        userStructure: Structure,
        allowLegacyTitleMatch: Boolean,
    ): ResolvedDocs {
        val corePaths = pagesByPath(coreStructure.navigation).keys
        // A path override stays at the Core location but inherits subjects from its authored location.
        val userNodes = inheritUserSubjects(userStructure.navigation, null)
        val overrides = pagesByPath(userNodes).filterKeys { it in corePaths }
        val merger = NavigationMerger(overrides, allowLegacyTitleMatch)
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
        private val allowLegacyTitleMatch: Boolean,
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
                    matchesByTitle(core, it)
                }?.also(additions::remove)
                resolve(core, user, inheritedSubjects)?.let(::add)
            }
            additions.mapNotNullTo(this) { resolve(null, it, inheritedSubjects) }
        }

        private fun matchesByTitle(core: NavigationNode, user: NavigationNode): Boolean {
            if (core.title != user.title) return false
            return when {
                core.path == null -> user.path == null
                user.path == null -> allowLegacyTitleMatch && user.hidden == true && user.items.isEmpty()
                else -> allowLegacyTitleMatch
            }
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

    private fun buildResolvedMergedLeaf(
        coreNode: NavigationNode,
        userNode: NavigationNode,
        subjects: List<String>,
    ): ResolvedNavigationNode {
        val mergePolicy = userNode.merge ?: MergePolicy.Append
        val corePath = resolveContentPath(coreNode.path!!, "core")
        val userPath = resolveContentPath(userNode.path!!, "user")

        val contentRefs = when (mergePolicy) {
            MergePolicy.Prepend -> listOf(
                ContentRef(Source.User, userPath),
                ContentRef(Source.Core, corePath),
            )
            MergePolicy.Replace -> listOf(
                ContentRef(Source.User, userPath),
            )
            else -> listOf(
                ContentRef(Source.Core, corePath),
                ContentRef(Source.User, userPath),
            )
        }

        return ResolvedNavigationNode(
            title = userNode.title,
            subjects = subjects,
            hidden = userNode.hidden ?: coreNode.hidden,
            items = emptyList(),
            path = coreNode.path,
            contentFormat = "markdown",
            contentRefs = contentRefs,
        )
    }

    private fun buildResolvedLeaf(
        targetNode: NavigationNode,
        source: Source,
        subjects: List<String>,
    ): ResolvedNavigationNode {
        val effectivePath = requireNotNull(targetNode.path)
        val contentPath = resolveContentPath(effectivePath, source.name.lowercase())
        return ResolvedNavigationNode(
            title = targetNode.title,
            subjects = subjects,
            items = emptyList(),
            path = effectivePath,
            contentFormat = "markdown",
            contentRefs = listOf(ContentRef(source, contentPath)),
        )
    }

    private fun buildResolvedGroup(
        node: NavigationNode,
        items: List<ResolvedNavigationNode>,
        subjects: List<String>,
    ): ResolvedNavigationNode {
        return ResolvedNavigationNode(
            title = node.title,
            subjects = subjects,
            hidden = node.hidden,
            items = items,
            path = null,
        )
    }

    private fun resolveContentPath(relativePath: String, sourcePrefix: String): String {
        return "content/$sourcePrefix/$relativePath"
    }
}
