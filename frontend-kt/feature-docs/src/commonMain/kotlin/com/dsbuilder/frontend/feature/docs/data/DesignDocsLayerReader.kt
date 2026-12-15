package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.dsbuilder.frontend.feature.docs.application.DocsStructureReader
import com.dsbuilder.frontend.feature.docs.domain.LinkRewrite
import com.dsbuilder.frontend.feature.docs.domain.MarkdownLocalLinks
import com.dsbuilder.frontend.feature.docs.domain.NavigationNode
import okio.Path.Companion.toPath

/** Снимок страниц слоя и проверенные пути к его бинарным ресурсам. */
internal data class DesignDocsLayer(
    val name: String,
    val structure: String,
    val pages: Map<String, String>,
    val assetDirectories: List<String>,
    val assetFiles: Map<String, String>,
)

internal class DesignDocsLayerReader(
    private val fileSystem: WorkspaceFileSystem,
    private val structureReader: DocsStructureReader,
    private val output: String,
) {
    fun read(name: String, directory: String): DesignDocsLayer {
        require(fileSystem.isDirectory(directory)) { "Design $name layer directory not found: $directory" }
        val root = fileSystem.canonicalPath(directory)
        require(!directory.isInside(output) && !root.isInside(output)) { "Design $name layer is inside $output" }
        val structure = checkedSource(root, "structure.json", name)
        val pages = pagePaths(structureReader.readStructure(structure).navigation).toSet()
        val assets = readAssets(root, name)
        val markdown = pages.associateWith { page ->
            require(isPagePath(page)) { "Invalid page path in design $name layer: $page" }
            val source = checkedSource(root, page, name)
            require(!fileSystem.isDirectory(source)) { "Expected a page file in design $name layer: $page" }
            MarkdownLocalLinks.rewrite(fileSystem.readText(source)) { destination ->
                rewriteLink(name, page, destination, pages, assets.files)
            }
        }
        return DesignDocsLayer(name, fileSystem.readText(structure), markdown, assets.directories, assets.files)
    }

    private fun checkedSource(root: String, relative: String, name: String): String {
        val path = fileSystem.resolve(root, relative)
        require(fileSystem.exists(path)) { "Missing file in design $name layer: $relative" }
        val real = fileSystem.canonicalPath(path)
        require(real.isInside(root) && !real.isInside(output)) { "Unsafe path in design $name layer: $relative" }
        return real
    }

    private fun readAssets(root: String, name: String): LayerAssets {
        val assets = LayerAssets()
        if (fileSystem.exists(fileSystem.resolve(root, "assets"))) {
            val directory = checkedSource(root, "assets", name)
            require(fileSystem.isDirectory(directory)) {
                "Expected an assets directory in design $name layer: $directory"
            }
            collectAssets(root, name, "", directory, emptySet(), assets)
        }
        return assets
    }

    private fun collectAssets(
        root: String,
        name: String,
        relative: String,
        directory: String,
        ancestors: Set<String>,
        assets: LayerAssets,
    ) {
        require(!output.isInside(directory)) { "Output directory is inside the assets of design $name layer" }
        require(directory !in ancestors) { "Directory cycle in design $name layer: assets/$relative" }
        assets.directories += relative
        val parents = ancestors + directory
        for (child in fileSystem.listFiles(directory)) {
            val filename = child.toPath().name
            val path = if (relative.isEmpty()) filename else "$relative/$filename"
            val real = checkedSource(root, "assets/$path", name)
            if (fileSystem.isDirectory(real)) {
                collectAssets(root, name, path, real, parents, assets)
            } else {
                assets.files[path] = real
            }
        }
    }

    private fun pagePaths(nodes: List<NavigationNode>): Sequence<String> = sequence {
        for (node in nodes) {
            node.path?.let { yield(it) }
            yieldAll(pagePaths(node.items))
        }
    }
}

private class LayerAssets {
    val directories = mutableListOf<String>()
    val files = mutableMapOf<String, String>()
}

private fun String.isInside(root: String): Boolean {
    val path = replace('\\', '/')
    val base = root.replace('\\', '/').trimEnd('/')
    return path == base || path.startsWith("$base/")
}

private fun isPagePath(path: String): Boolean =
    isRelativePath(path) && path.split('/').none { it.isBlank() || it == "." || it == ".." }

private fun isRelativePath(path: String): Boolean =
    !path.startsWith('/') && '\\' !in path && '\u0000' !in path && !WINDOWS_DRIVE.containsMatchIn(path)

private val WINDOWS_DRIVE = Regex("^[A-Za-z]:")

private fun rewriteLink(
    name: String,
    page: String,
    destination: String,
    pages: Set<String>,
    assets: Map<String, String>,
): LinkRewrite {
    if (!isRelativePath(destination)) return LinkRewrite.Reject("Absolute or invalid path in design $name page $page")
    val parent = page.substringBeforeLast('/', "")
    val target = (if (parent.isEmpty()) destination else "$parent/$destination").toPath(normalize = true).toString()
        .replace('\\', '/')
    val asset = target.removePrefix("assets/")
    return when {
        target == ".." || target.startsWith("../") ->
            LinkRewrite.Reject("Link leaves the design $name layer from $page")
        target in pages -> LinkRewrite.Keep
        target.startsWith("assets/") && asset in assets -> {
            val from = requireNotNull("content/$name/$page".toPath().parent)
            val to = "assets/$name/$asset".toPath()
            LinkRewrite.Replace(to.relativeTo(from).segments.joinToString("/"))
        }
        else -> LinkRewrite.Reject("Missing asset or unlisted page in design $name layer from $page")
    }
}
