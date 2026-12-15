package com.dsbuilder.frontend.cli

import com.dsbuilder.frontend.core.auth.EnvironmentReader
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import com.dsbuilder.frontend.feature.docs.domain.Manifest
import com.dsbuilder.frontend.feature.docs.domain.ResolvedDocs
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesignDocsBundleCliTest {
    private val policies = listOf("append", "prepend", "replace")

    @Test
    fun generateMergesVerticalAndPackagesItsAssets() = runTest {
        val repo = Files.createTempDirectory("design-docs-test").toFile()
        val runtime = defaultClientRuntime()
        try {
            val vertical = repo.resolve("verticals/test")
            writeLayers(repo, vertical)
            val workspace = object : WorkspaceFileSystem by runtime.fileSystem {
                override fun currentWorkingDirectory(): String = vertical.absolutePath
            }
            val cli = DsBuilderCli(runtime.copy(fileSystem = workspace, environmentReader = EnvironmentReader { null }))
            val archive = repo.resolve("bundle.tar.gz")
            val result = cli.execute(
                listOf(
                    "docs",
                    "generate",
                    "--platform",
                    "design",
                    "--artifact-version",
                    "1.2.3",
                    "--output",
                    archive.path,
                ),
            )
            assertEquals(0, result.exitCode, result.output)
            assertTrue("dsbuilder-design" in result.output)
            val docs = vertical.resolve(".sdds/temp/docs")
            val manifest = Json.decodeFromString<Manifest>(docs.resolve("manifest.json").readText())
            assertEquals("vertical", manifest.designSystem.id)
            assertEquals("1.2.3", manifest.designSystem.version)
            assertEquals("design", manifest.platform)
            val nodes = Json.decodeFromString<ResolvedDocs>(docs.resolve("docs.json").readText()).navigation
            assertEquals(policies.map { "New $it" } + "Original", nodes.map { it.title })
            assertEquals(
                listOf(listOf("core", "user"), listOf("user", "core"), listOf("user"), listOf("core")),
                nodes.map { node -> node.contentRefs.map { it.path.split('/')[1] } },
            )
            assertEquals("content/core/page.md", nodes.last().contentRefs.single().path)
            val tar = GZIPInputStream(archive.inputStream()).use { it.readBytes() }.decodeToString()
            for ((layer, asset) in listOf("core" to "unique-core-asset", "user" to "unique-docs-asset")) {
                assertTrue("assets/$layer/logo.svg" in tar)
                assertTrue(asset in tar)
                assertTrue("![logo](../../assets/$layer/logo.svg)" in tar)
            }
        } finally {
            runtime.close()
            repo.deleteRecursively()
        }
    }

    private fun writeLayers(repo: File, vertical: File) {
        val core = repo.resolve("core")
        val user = vertical.resolve("docs")
        val pages = policies.map { """{"title":"$it","path":"$it.md"}""" }
        val overrides = policies.map { """{"title":"New $it","path":"$it.md","merge":"$it"}""" }
        val original = """{"title":"Original","path":"page.md"}"""
        val draft = """{"title":"Unpublished","path":"page.md","merge":"replace"}"""
        writeStructure(core, pages + """{"title":"Hidden","path":"hidden.md"}""" + original)
        val hiddenPage = """{"title":"Hidden","hidden":true}"""
        val drafts = """{"title":"Drafts","hidden":true,"items":[$draft]}"""
        writeStructure(user, overrides + hiddenPage + drafts)
        core.resolve("page.md").writeText("Published")
        user.resolve("page.md").writeText("Draft")
        core.resolve("hidden.md").writeText("hidden")
        for (layer in listOf(core, user)) {
            layer.resolve("assets").mkdirs()
            layer.resolve("assets/logo.svg").writeText("unique-${layer.name}-asset")
            policies.forEach { layer.resolve("$it.md").writeText("![logo](assets/logo.svg)") }
        }
        vertical.resolve(".sdds").mkdirs()
        vertical.resolve(".sdds/config.json").writeText(
            """{"projectId":"test","designSystemId":"vertical",
               "credential":{"type":"env","name":"DSBUILDER_API_KEY"}}""",
        )
    }

    private fun writeStructure(directory: File, nodes: List<String>) {
        directory.mkdirs()
        val structure = """{"schemaVersion":"1.0","navigation":[${nodes.joinToString()}]}"""
        directory.resolve("structure.json").writeText(structure)
    }
}
