package com.dsbuilder.frontend.feature.docs.domain

internal fun buildResolvedMergedLeaf(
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

internal fun buildResolvedLeaf(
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

internal fun buildResolvedGroup(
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
