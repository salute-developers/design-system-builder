package com.dsbuilder.frontend.feature.docs.application

import com.dsbuilder.frontend.feature.docs.domain.DocsValidationEngine
import com.dsbuilder.frontend.feature.docs.domain.DocumentationArtifactContext
import com.dsbuilder.frontend.feature.docs.domain.DocumentationPlatformContext
import com.dsbuilder.frontend.feature.docs.domain.Manifest
import com.dsbuilder.frontend.feature.docs.domain.NavigationNode
import com.dsbuilder.frontend.feature.docs.domain.ResolvedDocs
import com.dsbuilder.frontend.feature.docs.domain.Structure
import com.dsbuilder.frontend.feature.docs.domain.ValidationError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DocsGenerateUseCaseTest {
    @Test
    fun `React and design resolve a page override across groups and drops empty groups`() = runTest {
        val page = NavigationNode(title = "Button", path = "button.md")
        val core = Structure("1.0", listOf(NavigationNode("Components", items = listOf(page))))
        val hiddenPage = page.copy(title = "Кнопка", hidden = true)
        val user = Structure("1.0", listOf(NavigationNode("Vertical", items = listOf(hiddenPage))))

        for (platform in listOf("compose", "android-view", "swiftui", "uikit", "design", "react")) {
            val codec = RecordingDocsCodec()
            val generator = useCase(RecordingDocsFileSystem(), codec, null, core = core, user = user)
            assertIs<DocsGenerateResult.Success>(
                generator.execute(DocsGenerateCommand("/docs", "/out.tar.gz", platform)),
            )
            val nodes = requireNotNull(codec.docs).navigation
            if (platform in setOf("react", "design")) {
                assertTrue(nodes.isEmpty())
            } else {
                assertEquals(listOf("Components", "Vertical"), nodes.map { it.title }, platform)
                assertEquals("button.md", nodes.first().items.single().path, platform)
                assertTrue(nodes.last().items.isEmpty(), platform)
            }
        }
    }

    @Test
    fun `validation errors fail generation without creating archive`() = runTest {
        val fileSystem = RecordingDocsFileSystem()
        val codec = RecordingDocsCodec()
        val useCase = DocsGenerateUseCase(
            designAggregator = DesignDocsAggregator { error("Unexpected design aggregation") },
            structureReader = object : DocsStructureReader {
                override fun readStructure(path: String) = Structure("1.0", emptyList())
            },
            platformContextReader = DocsPlatformContextReader { platformContext() },
            projectContextReader = object : DocsProjectContextReader {
                override fun designSystemId() = "design-system"

                override fun designSystemVersion() = "0.0.0"
            },
            codec = codec,
            fileSystem = fileSystem,
            validationEngine = object : DocsValidationEngine {
                override fun validate(
                    resolvedDocs: ResolvedDocs,
                    manifest: Manifest,
                    docsDir: String,
                ) = listOf(ValidationError.MissingArtifact("content", "directory"))
            },
        )

        val result = useCase.execute(DocsGenerateCommand("/docs", "/output/docs.tar.gz", "compose"))

        val failure = assertIs<DocsGenerateResult.ValidationFailed>(result)
        assertEquals(listOf(ValidationError.MissingArtifact("content", "directory")), failure.errors)
        assertFalse(fileSystem.archiveCreated)
    }

    @Test
    fun `platform artifact version is written to manifest`() = runTest {
        val fileSystem = RecordingDocsFileSystem()
        val codec = RecordingDocsCodec()
        val useCase = useCase(fileSystem, codec, platformContext(version = "0.12.0"))

        val result = useCase.execute(DocsGenerateCommand("/docs", "/output/docs.tar.gz", "compose"))

        assertIs<DocsGenerateResult.Success>(result)
        assertEquals("0.12.0", codec.manifest?.designSystem?.version)
        assertTrue(fileSystem.archiveCreated)
    }

    @Test
    fun `missing platform context uses project context version`() = runTest {
        val fileSystem = RecordingDocsFileSystem()
        val codec = RecordingDocsCodec()
        val useCase = useCase(fileSystem, codec, null, fallbackVersion = "0.0.0")

        val result = useCase.execute(DocsGenerateCommand("/docs", "/output/docs.tar.gz", "compose"))

        assertIs<DocsGenerateResult.Success>(result)
        assertEquals("0.0.0", codec.manifest?.designSystem?.version)
        assertTrue(fileSystem.archiveCreated)
    }

    @Test
    fun `missing user structure generates core only bundle`() = runTest {
        val fileSystem = RecordingDocsFileSystem()
        val codec = RecordingDocsCodec()
        val coreStructure = Structure(
            schemaVersion = "1.0",
            navigation = listOf(NavigationNode(title = "Button", path = "components/Button.md")),
        )
        val useCase = DocsGenerateUseCase(
            designAggregator = DesignDocsAggregator { error("Unexpected design aggregation") },
            structureReader = object : DocsStructureReader {
                override fun readStructure(path: String) = coreStructure

                override fun readOptionalStructure(path: String): Structure? = null
            },
            platformContextReader = DocsPlatformContextReader { null },
            projectContextReader = object : DocsProjectContextReader {
                override fun designSystemId() = "design-system"

                override fun designSystemVersion() = "0.0.0"
            },
            codec = codec,
            fileSystem = fileSystem,
            validationEngine = object : DocsValidationEngine {
                override fun validate(
                    resolvedDocs: ResolvedDocs,
                    manifest: Manifest,
                    docsDir: String,
                ) = emptyList<ValidationError>()
            },
        )

        val result = useCase.execute(DocsGenerateCommand("/docs", "/output/docs.tar.gz", "compose"))

        assertIs<DocsGenerateResult.Success>(result)
        assertEquals("Button", codec.docs?.navigation?.single()?.title)
        assertTrue(fileSystem.archiveCreated)
    }

    @Test
    fun `platform mismatch fails generation without creating archive`() = runTest {
        val fileSystem = RecordingDocsFileSystem()
        val result = useCase(
            fileSystem,
            RecordingDocsCodec(),
            platformContext(platform = "android-view"),
        ).execute(DocsGenerateCommand("/docs", "/output/docs.tar.gz", "compose"))

        val failure = assertIs<DocsGenerateResult.Failed>(result)
        assertContains(failure.message, "Platform context mismatch")
        assertFalse(fileSystem.archiveCreated)
    }

    private fun useCase(
        fileSystem: RecordingDocsFileSystem,
        codec: RecordingDocsCodec,
        platformContext: DocumentationPlatformContext?,
        fallbackVersion: String = "0.0.0",
        core: Structure = Structure("1.0", emptyList()),
        user: Structure? = null,
    ) = DocsGenerateUseCase(
        designAggregator = DesignDocsAggregator { error("Unexpected design aggregation") },
        structureReader = object : DocsStructureReader {
            override fun readStructure(path: String) = core

            override fun readOptionalStructure(path: String) = user
        },
        platformContextReader = DocsPlatformContextReader { platformContext },
        projectContextReader = object : DocsProjectContextReader {
            override fun designSystemId() = "design-system"

            override fun designSystemVersion() = fallbackVersion
        },
        codec = codec,
        fileSystem = fileSystem,
        validationEngine = object : DocsValidationEngine {
            override fun validate(
                resolvedDocs: ResolvedDocs,
                manifest: Manifest,
                docsDir: String,
            ) = emptyList<ValidationError>()
        },
    )

    private fun platformContext(
        version: String = "0.12.0",
        platform: String = "compose",
    ) = DocumentationPlatformContext(
        artifact = DocumentationArtifactContext("sdds-sbcom-compose", version),
        platform = platform,
    )

    private class RecordingDocsCodec : DocsCodec {
        var docs: ResolvedDocs? = null
        var manifest: Manifest? = null

        override fun serializeResolvedDocs(docs: ResolvedDocs): String {
            this.docs = docs
            return "{}"
        }

        override fun serializeManifest(manifest: Manifest): String {
            this.manifest = manifest
            return "{}"
        }
    }

    private class RecordingDocsFileSystem : DocsFileSystem {
        var archiveCreated = false

        override fun writeFile(path: String, content: String) = Unit

        override fun createTarGzArchive(sourceDir: String, tarGzPath: String) {
            archiveCreated = true
        }
    }
}
