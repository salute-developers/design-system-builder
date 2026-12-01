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

    /** Слияние навигации по заголовкам внутри группы для существующих платформенных деревьев. */
    public fun merge(
        coreStructure: Structure,
        userStructure: Structure,
    ): ResolvedDocs {
        val resolvedNodes =
            mergeNodes(coreStructure.navigation, userStructure.navigation, inheritedSubjects = emptyList())
        return ResolvedDocs(resolvedNodes)
    }

    private fun mergeNodes(
        coreNodes: List<NavigationNode>,
        userNodes: List<NavigationNode>,
        inheritedSubjects: List<String>,
    ): List<ResolvedNavigationNode> {
        val userByTitle = userNodes.filter { it.path == null }.associateBy { it.title }

        val result = mutableListOf<ResolvedNavigationNode>()

        for (coreNode in coreNodes) {
            val mergedNode = buildMergedNode(coreNode, userNodes, userByTitle, inheritedSubjects)
            if (mergedNode.hidden != true) {
                result.add(mergedNode)
            }
        }

        // Add new user nodes that are not in core
        val coreTitles = coreNodes.map { it.title }
        for (userNode in userNodes) {
            if (userNode.title !in coreTitles) {
                addUserOnlyNode(userNode, inheritedSubjects, result)
            }
        }

        return result
    }

    private fun buildMergedNode(
        coreNode: NavigationNode,
        userNodes: List<NavigationNode>,
        userByTitle: Map<String, NavigationNode>,
        inheritedSubjects: List<String>,
    ): ResolvedNavigationNode {
        val userMatch = userNodes.firstOrNull { it.title == coreNode.title }

        return if (userMatch != null) {
            mergeNodeByContent(coreNode, userMatch, inheritedSubjects)
        } else if (coreNode.path != null) {
            buildResolvedLeaf(
                targetNode = coreNode,
                source = Source.Core,
                subjects = resolveSubjects(coreNode, inheritedSubjects),
            )
        } else {
            buildMergedGroup(coreNode, userByTitle, inheritedSubjects)
        }
    }

    private fun buildMergedGroup(
        coreNode: NavigationNode,
        userByTitle: Map<String, NavigationNode>,
        inheritedSubjects: List<String>,
    ): ResolvedNavigationNode {
        val userGroup = userByTitle[coreNode.title]
        val childSubjects = resolveSubjects(coreNode, inheritedSubjects)
        val userChildren = if (userGroup != null && userGroup.items.isNotEmpty()) {
            userGroup.items
        } else {
            emptyList()
        }
        val mergedChildren = mergeNodes(coreNode.items, userChildren, childSubjects)
        return buildResolvedGroup(coreNode, mergedChildren, childSubjects)
    }

    private fun addUserOnlyNode(
        userNode: NavigationNode,
        inheritedSubjects: List<String>,
        result: MutableList<ResolvedNavigationNode>,
    ) {
        if (userNode.path != null) {
            val userSubjects = userNode.subjects ?: inheritedSubjects
            if (userNode.hidden != true) {
                result.add(buildResolvedLeaf(userNode, Source.User, userSubjects))
            }
        } else {
            val userSubjects = userNode.subjects ?: inheritedSubjects
            val mergedChildren = mergeNodes(emptyList(), userNode.items, userSubjects)
            val resolvedGroup = buildResolvedGroup(userNode, mergedChildren, userSubjects)
            if (resolvedGroup.hidden != true) {
                result.add(resolvedGroup)
            }
        }
    }

    private fun mergeNodeByContent(
        coreNode: NavigationNode,
        userNode: NavigationNode,
        inheritedSubjects: List<String>,
    ): ResolvedNavigationNode {
        val userSubjects = userNode.subjects ?: inheritedSubjects
        val coreSubjects = coreNode.subjects ?: inheritedSubjects

        if (coreNode.path != null && userNode.path == null && userNode.items.isEmpty()) {
            // User node targets a core page but is defined as group — merge children
            val childSubjects = userSubjects.ifEmpty { coreSubjects }
            val mergedChildren = mergeNodes(coreNode.items, userNode.items, childSubjects)
            return buildResolvedGroup(userNode, mergedChildren, childSubjects)
        }

        if (coreNode.path != null && userNode.path != null) {
            // Both are pages — merge contentRefs
            return buildResolvedMergedLeaf(coreNode, userNode, userSubjects)
        }

        // Fallback: treat as group
        val mergedChildren = mergeNodes(coreNode.items, userNode.items, userSubjects)
        return buildResolvedGroup(userNode, mergedChildren, userSubjects)
    }

    private fun resolveSubjects(node: NavigationNode, inherited: List<String>): List<String> {
        return node.subjects ?: inherited
    }
}
