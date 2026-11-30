package com.dsbuilder.frontend.feature.docs.data

import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.dsbuilder.frontend.feature.docs.application.DesignDocsRequest
import com.dsbuilder.frontend.feature.docs.application.DocsAggregationResult
import com.dsbuilder.frontend.feature.docs.domain.DocumentationArtifactContext
import com.dsbuilder.frontend.feature.docs.domain.DocumentationPlatformContext
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.BufferedSink
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

class FilesystemDesignDocsAggregatorTest {
    private val fs = MemoryFileSystem("/repo/verticals/example")
    private val docsDir = fs.absolutePath(".sdds/temp/docs")
    private val page = "components/button/overview.md"

    @Test
    fun discoversNearestCoreAndCurrentLayerAndReplacesStaleTree() = runTest {
        val core = "/repo/verticals/core"
        val user = fs.absolutePath("docs")
        val structure = """
            {"schemaVersion":"1","navigation":[{"title":"Group","items":[
              {"title":"Button","path":"$page"},{"title":"Other","path":"components/other.md"}]}]}
        """.trimIndent()
        fs.put("/repo/core/structure.json", "unreachable")
        val markdown = "![Anatomy](../../assets/icons/a.png?v=2#x) [Other](../other.md#part)"
        val rewritten = "![Anatomy](../../../../assets/%s/icons/a.png?v=2#x) [Other](../other.md#part)"
        for (layer in listOf(core, user)) {
            fs.put("$layer/structure.json", structure)
            fs.put("$layer/$page", markdown)
            fs.put("$layer/components/other.md", "# Other")
        }
        val coreImage = byteArrayOf(0, -1, 42)
        val userImage = byteArrayOf(-1, 1, 0)
        fs.putBytes("$core/assets/icons/a.png", coreImage)
        fs.putBytes("$user/assets/icons/a.png", userImage)
        fs.putBytes("$core/assets/empty.bin", byteArrayOf())
        fs.put("$docsDir/old/subdir/stale.md", "stale")
        fs.put(fs.absolutePath(".sdds/temp/keep.txt"), "sibling")

        assertEquals(DocsAggregationResult.Aggregated(docsDir, "dsbuilder-design"), aggregate())

        assertFalse(fs.exists("$docsDir/old"))
        assertEquals("sibling", fs.readText(fs.absolutePath(".sdds/temp/keep.txt")))
        for (name in listOf("core", "user")) {
            assertEquals(structure, fs.readText("$docsDir/structure-$name.json"))
            assertEquals(rewritten.replace("%s", name), fs.readText("$docsDir/content/$name/$page"))
        }
        assertContentEquals(coreImage, fs.readBytes("$docsDir/assets/core/icons/a.png"))
        assertContentEquals(userImage, fs.readBytes("$docsDir/assets/user/icons/a.png"))
        assertContentEquals(byteArrayOf(), fs.readBytes("$docsDir/assets/core/empty.bin"))
        val context = FilesystemPlatformContextReader(fs, Json).read("$docsDir/meta/platform-context.json")
        val artifact = DocumentationArtifactContext("sdds-design-docs", "1.2.0")
        assertEquals(DocumentationPlatformContext(artifact, "design"), context)
    }

    @Test
    fun generatesCoreOnlyWhenVerticalHasNoDocsDirectory() = runTest {
        val core = "/repo/core"
        fs.createDirectories("/repo/verticals/core")
        fs.put("$core/structure.json", structure("intro.md"))
        fs.put("$core/intro.md", "intro")
        fs.put("$docsDir/structure-user.json", "stale")
        assertIs<DocsAggregationResult.Aggregated>(aggregate())
        assertEquals("intro", fs.readText("$docsDir/content/core/intro.md"))
        assertFalse(fs.exists("$docsDir/structure-user.json"))
    }

    @Test
    fun explicitPathsTakePrecedenceAndMissingExplicitLayerFails() = runTest {
        fs.put("/repo/core/structure.json", "unreachable")
        fs.put(fs.absolutePath("docs/structure.json"), "unreachable")
        for (layer in listOf("/other/core", fs.absolutePath("local-layer"))) {
            fs.put("$layer/structure.json", structure("intro.md"))
            fs.put("$layer/intro.md", layer)
        }
        assertIs<DocsAggregationResult.Aggregated>(aggregate(core = "/other/core", user = "local-layer"))
        assertEquals("/other/core", fs.readText("$docsDir/content/core/intro.md"))
        assertEquals(fs.absolutePath("local-layer"), fs.readText("$docsDir/content/user/intro.md"))
        val failure = assertIs<DocsAggregationResult.Failed>(aggregate(core = "/other/core", user = "missing-layer"))
        assertContains(failure.message, "missing-layer")
    }

    @Test
    fun missingCoreAndVersionFailBeforeChangingOutput() = runTest {
        val prior = "$docsDir/docs.json"
        fs.put(prior, "previous")
        val noCore = assertIs<DocsAggregationResult.Failed>(aggregate())
        assertContains(noCore.message, "core/structure.json")
        assertContains(noCore.message, "--design-core")
        assertEquals("previous", fs.readText(prior))
        for (version in listOf(null, "  ")) {
            val noVersion = assertIs<DocsAggregationResult.Failed>(aggregate(version = version))
            assertContains(noVersion.message, "--artifact-version")
            assertEquals("previous", fs.readText(prior))
        }
    }

    @Test
    fun missingAndUnsafePagePathsFailWithLayerAndPath() = runTest {
        val core = "/repo/core"
        fs.put("/repo/outside.md", "outside")
        for (path in listOf("missing.md", "../outside.md", "/repo/outside.md")) {
            fs.put("$core/structure.json", structure(path))
            val failure = assertIs<DocsAggregationResult.Failed>(aggregate())
            assertContains(failure.message, "core")
            assertContains(failure.message, path)
            assertFalse(fs.exists(docsDir))
        }
    }

    @Test
    fun reportsOriginalLinkAndPageForUnsafeMissingAndUnlistedTargets() = runTest {
        val core = "/repo/core"
        fs.put("$core/structure.json", structure(page))
        fs.put("$core/unlisted.md", "present but omitted from structure")
        fs.put("/repo/outside.md", "outside")
        val links = listOf(
            "../../../outside.md",
            "/repo/outside.md",
            "../../assets/missing.png?v=2#x",
            "../../unlisted.md",
        )
        for (link in links) {
            fs.put("$core/$page", "[destination]($link)")
            val failure = assertIs<DocsAggregationResult.Failed>(aggregate())
            assertContains(failure.message, page)
            assertContains(failure.message, link)
            assertFalse(fs.exists(docsDir))
        }
    }

    @Test
    fun rejectsSourceLocatedInsideOutputBeforeClearingIt() = runTest {
        fs.put("$docsDir/source/structure.json", structure("intro.md"))
        fs.put("$docsDir/source/intro.md", "original")
        assertIs<DocsAggregationResult.Failed>(aggregate(core = "$docsDir/source"))
        assertEquals("original", fs.readText("$docsDir/source/intro.md"))
    }

    @Test
    fun checksResolvedFileIsInsideItsLayer() = runTest {
        fs.put("/repo/core/structure.json", structure(page))
        fs.put("/repo/core/$page", "link")
        fs.put("/outside.md", "outside")
        val linked = object : WorkspaceFileSystem by fs {
            override fun canonicalPath(path: String): String = if (path == "/repo/core/$page") "/outside.md" else path
        }
        val failure = assertIs<DocsAggregationResult.Failed>(aggregate(fileSystem = linked))
        assertContains(failure.message, page)
        assertFalse(fs.exists(docsDir))
    }

    private fun structure(page: String) = """{"schemaVersion":"1","navigation":[{"title":"Page","path":"$page"}]}"""

    private suspend fun aggregate(
        core: String? = null,
        user: String? = null,
        version: String? = "1.2.0",
        fileSystem: WorkspaceFileSystem = fs,
    ): DocsAggregationResult =
        FilesystemDesignDocsAggregator(fileSystem, FilesystemStructureReader(fileSystem, Json), Json)
            .aggregate(DesignDocsRequest(core, user, version))
}

private class MemoryFileSystem(private val cwd: String) : WorkspaceFileSystem {
    private val directories = mutableSetOf<String>()
    private val files = mutableMapOf<String, ByteArray>()

    fun put(path: String, text: String) = putBytes(path, text.encodeToByteArray())

    fun putBytes(path: String, bytes: ByteArray) {
        createDirectories(requireNotNull(parent(path)))
        writeBytes(path, bytes)
    }

    override fun currentWorkingDirectory() = cwd

    override fun parent(path: String): String? = path.toPath().parent?.toString()

    override fun resolve(parent: String, child: String): String =
        parent.toPath().resolve(child, normalize = true).toString()

    override fun absolutePath(path: String): String = resolve(cwd, path)

    override fun exists(path: String) = path in directories || path in files

    override fun isDirectory(path: String) = path in directories

    override fun createDirectories(path: String) {
        directories += generateSequence(path, ::parent)
    }

    override fun listFiles(path: String): List<String> = (files.keys + directories).filter { parent(it) == path }

    override fun readText(path: String) = readBytes(path).decodeToString()

    override fun readBytes(path: String) = files.getValue(path)

    override fun writeText(path: String, text: String) = writeBytes(path, text.encodeToByteArray())

    override fun writeBytes(path: String, bytes: ByteArray) {
        check(parent(path) in directories)
        files[path] = bytes
    }

    override fun sink(path: String): BufferedSink = error("Unused in aggregation")

    override fun deleteFile(path: String) {
        check(listFiles(path).isEmpty())
        directories.remove(path)
        files.remove(path)
    }
}
