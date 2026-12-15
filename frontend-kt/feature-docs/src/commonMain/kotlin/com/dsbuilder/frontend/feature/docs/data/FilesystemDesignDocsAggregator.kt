package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.dsbuilder.frontend.feature.docs.application.DesignDocsAggregator
import com.dsbuilder.frontend.feature.docs.application.DesignDocsRequest
import com.dsbuilder.frontend.feature.docs.application.DocsAggregationResult
import com.dsbuilder.frontend.feature.docs.application.DocsStructureReader
import com.dsbuilder.frontend.feature.docs.domain.DocumentationArtifactContext
import com.dsbuilder.frontend.feature.docs.domain.DocumentationPlatformContext
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException

/** Собирает дерево общей документации дизайна и необязательного слоя вертикали. */
internal class FilesystemDesignDocsAggregator(
    private val fileSystem: WorkspaceFileSystem,
    private val structureReader: DocsStructureReader,
    private val json: Json,
) : DesignDocsAggregator {
    @Suppress("TooGenericExceptionCaught")
    override suspend fun aggregate(request: DesignDocsRequest): DocsAggregationResult = try {
        val version = requireNotNull(request.artifactVersion?.takeIf { it.isNotBlank() }) {
            "Design docs aggregation requires --artifact-version (usually the documentation repository's Git tag)"
        }
        val cwd = fileSystem.canonicalPath(fileSystem.currentWorkingDirectory())
        val docsDir = fileSystem.resolve(cwd, ".sdds/temp/docs")
        val core = request.coreDir?.let(fileSystem::absolutePath) ?: discoverCore(cwd)
        val user = request.layerDir?.let(fileSystem::absolutePath)
            ?: fileSystem.resolve(cwd, "docs").takeIf(fileSystem::exists)
        val layers = DesignDocsLayerReader(fileSystem, structureReader, docsDir)
        val coreLayer = layers.read("core", core)
        val userLayer = user?.let { layers.read("user", it) }

        // Проверяем исходники до очистки предыдущей сборки.
        ensureOutputParents(cwd)
        fileSystem.deleteRecursively(docsDir)
        writeLayer(docsDir, coreLayer)
        userLayer?.let { writeLayer(docsDir, it) }
        val context = DocumentationPlatformContext(DocumentationArtifactContext("sdds-design-docs", version), "design")
        writeText(docsDir, "meta/platform-context.json", json.encodeToString(context))
        DocsAggregationResult.Aggregated(docsDir, "dsbuilder-design")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        DocsAggregationResult.Failed("Failed to aggregate design docs: ${error.message}")
    }

    private fun discoverCore(cwd: String): String {
        val core = generateSequence(cwd, fileSystem::parent)
            .map { dir -> fileSystem.resolve(dir, "core") }
            .firstOrNull { dir ->
                val structure = fileSystem.resolve(dir, "structure.json")
                fileSystem.exists(structure) && !fileSystem.isDirectory(structure)
            }
        return requireNotNull(core) {
            "Cannot find core/structure.json in this workspace or its ancestors. Use --design-core."
        }
    }

    private fun ensureOutputParents(cwd: String) {
        for (relative in listOf(".sdds", ".sdds/temp")) {
            val path = fileSystem.resolve(cwd, relative)
            require(!fileSystem.exists(path) || fileSystem.canonicalPath(path) == path) {
                "Cannot replace design docs through a symbolic link at $path"
            }
        }
    }

    private fun writeLayer(docsDir: String, layer: DesignDocsLayer) {
        writeText(docsDir, "structure-${layer.name}.json", layer.structure)
        for ((page, markdown) in layer.pages) {
            writeText(docsDir, "content/${layer.name}/$page", markdown)
        }
        for (directory in layer.assetDirectories) {
            fileSystem.createDirectories(fileSystem.resolve(docsDir, "assets/${layer.name}/$directory"))
        }
        for ((relative, source) in layer.assetFiles) {
            val path = fileSystem.resolve(docsDir, "assets/${layer.name}/$relative")
            fileSystem.writeBytes(path, fileSystem.readBytes(source))
        }
    }

    private fun writeText(docsDir: String, relative: String, content: String) {
        val path = fileSystem.resolve(docsDir, relative)
        val directory = relative.substringBeforeLast('/', "")
        fileSystem.createDirectories(if (directory.isEmpty()) docsDir else fileSystem.resolve(docsDir, directory))
        fileSystem.writeText(path, content)
    }
}
