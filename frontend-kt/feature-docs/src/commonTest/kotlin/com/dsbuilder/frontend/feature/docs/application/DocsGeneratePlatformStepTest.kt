package com.dsbuilder.frontend.feature.docs.application

import com.dsbuilder.frontend.core.domain.TargetPlatform
import com.dsbuilder.frontend.feature.docs.domain.DocsValidationEngine
import com.dsbuilder.frontend.feature.docs.domain.DocumentationArtifactContext
import com.dsbuilder.frontend.feature.docs.domain.DocumentationPlatformContext
import com.dsbuilder.frontend.feature.docs.domain.Manifest
import com.dsbuilder.frontend.feature.docs.domain.ResolvedDocs
import com.dsbuilder.frontend.feature.docs.domain.Structure
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocsGeneratePlatformStepTest {
    @Test
    fun platformStepBuildsTheTreeWhenDocsDirIsNotGiven() = runTest {
        val aggregator = RecordingAggregator(
            DocsAggregationResult.Aggregated(docsDir = "/repo/.sdds/temp/docs", toolchain = "ios"),
        )
        val useCase = useCase(aggregator, configuredPlatforms = listOf(TargetPlatform.SWIFT_UI))

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz"),
        )

        val success = assertIs<DocsGenerateResult.Success>(result)
        assertEquals("/repo/.sdds/temp/docs", success.docsDir)
        assertEquals("ios", success.aggregatedBy)
        assertEquals(listOf(TargetPlatform.SWIFT_UI), aggregator.requests.map { it.first })
    }

    @Test
    fun explicitDocsDirKeepsTheReadyTreeAndSkipsThePlatformStep() = runTest {
        val aggregator = RecordingAggregator(DocsAggregationResult.Skipped)
        val useCase = useCase(aggregator, configuredPlatforms = listOf(TargetPlatform.SWIFT_UI))

        val result = useCase.execute(
            DocsGenerateCommand(
                artifactVersion = VERSION,
                docsDir = "/prepared/docs",
                outputGzipPath = "/out/docs.tar.gz",
            ),
        )

        val success = assertIs<DocsGenerateResult.Success>(result)
        assertEquals("/prepared/docs", success.docsDir)
        assertNull(success.aggregatedBy)
        assertTrue(aggregator.requests.isEmpty())
    }

    @Test
    fun noAggregateFlagKeepsTheDefaultTree() = runTest {
        val aggregator = RecordingAggregator(DocsAggregationResult.Skipped)
        val useCase = useCase(aggregator, configuredPlatforms = listOf(TargetPlatform.SWIFT_UI))

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz", aggregate = false),
        )

        assertEquals(".sdds/temp/docs", assertIs<DocsGenerateResult.Success>(result).docsDir)
        assertTrue(aggregator.requests.isEmpty())
    }

    @Test
    fun platformWithoutToolchainFallsBackToTheDefaultTree() = runTest {
        val aggregator = RecordingAggregator(DocsAggregationResult.Skipped)
        val useCase = useCase(aggregator, configuredPlatforms = emptyList())

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz", platform = "compose"),
        )

        val success = assertIs<DocsGenerateResult.Success>(result)
        assertEquals(".sdds/temp/docs", success.docsDir)
        assertNull(success.aggregatedBy)
        assertEquals(listOf(TargetPlatform.COMPOSE), aggregator.requests.map { it.first })
    }

    @Test
    fun failedPlatformStepStopsBeforeBuildingThePackage() = runTest {
        val aggregator = RecordingAggregator(DocsAggregationResult.Failed("Toolchain 'ios' failed with exit code 1."))
        val fileSystem = RecordingDocsFileSystem()
        val useCase = useCase(aggregator, listOf(TargetPlatform.SWIFT_UI), fileSystem)

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz"),
        )

        assertEquals("Toolchain 'ios' failed with exit code 1.", assertIs<DocsGenerateResult.Failed>(result).message)
        assertTrue(fileSystem.writes.isEmpty())
        assertTrue(!fileSystem.archiveCreated)
    }

    @Test
    fun platformIsTakenFromProjectConfigWhenTheOptionIsAbsent() = runTest {
        val aggregator = RecordingAggregator(
            DocsAggregationResult.Aggregated(docsDir = "/repo/.sdds/temp/docs", toolchain = "android"),
        )
        val useCase = useCase(aggregator, configuredPlatforms = listOf(TargetPlatform.COMPOSE))

        useCase.execute(
            DocsGenerateCommand(
                artifactVersion = VERSION,
                outputGzipPath = "/out/docs.tar.gz",
                toolOverride = "/tools/gradlew",
            ),
        )

        assertEquals(TargetPlatform.COMPOSE to "/tools/gradlew", aggregator.requests.single())
    }

    /**
     * Историческое умолчание команды: до делегатов `docs generate` без `--platform` собирал
     * compose-пакет, и проекты, не объявившие платформу, должны продолжать работать так же.
     */
    @Test
    fun projectWithoutDeclaredPlatformKeepsTheHistoricalComposeDefault() = runTest {
        val aggregator = RecordingAggregator(DocsAggregationResult.Skipped)
        val useCase = useCase(aggregator, configuredPlatforms = emptyList())

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz"),
        )

        assertEquals(".sdds/temp/docs", assertIs<DocsGenerateResult.Success>(result).docsDir)
        assertEquals(listOf(TargetPlatform.COMPOSE), aggregator.requests.map { it.first })
    }

    /**
     * Регрессия: неверный config нельзя превращать в умолчание — иначе опечатка в `platforms`
     * даёт молча собранный compose-пакет с `designSystem.id = unknown`.
     */
    @Test
    fun brokenProjectConfigStopsGenerationInsteadOfFallingBackToCompose() = runTest {
        val aggregator = RecordingAggregator(DocsAggregationResult.Skipped)
        val fileSystem = RecordingDocsFileSystem()
        val useCase = useCase(
            aggregator,
            DocsPlatformsRead.Invalid("Error: unknown platform 'ios' in /repo/.sdds/config.json."),
            fileSystem,
        )

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz"),
        )

        assertEquals(
            "Error: unknown platform 'ios' in /repo/.sdds/config.json.",
            assertIs<DocsGenerateResult.Failed>(result).message,
        )
        assertTrue(aggregator.requests.isEmpty())
        assertTrue(fileSystem.writes.isEmpty())
    }

    @Test
    fun projectWithoutConfigKeepsTheHistoricalComposeDefault() = runTest {
        val aggregator = RecordingAggregator(DocsAggregationResult.Skipped)
        val useCase = useCase(aggregator, DocsPlatformsRead.NotInitialized)

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz"),
        )

        assertEquals(".sdds/temp/docs", assertIs<DocsGenerateResult.Success>(result).docsDir)
        assertEquals(listOf(TargetPlatform.COMPOSE), aggregator.requests.map { it.first })
    }

    @Test
    fun severalConfiguredPlatformsRequireAnExplicitChoice() = runTest {
        val useCase = useCase(
            RecordingAggregator(DocsAggregationResult.Skipped),
            configuredPlatforms = listOf(TargetPlatform.SWIFT_UI, TargetPlatform.COMPOSE),
        )

        val result = useCase.execute(
            DocsGenerateCommand(artifactVersion = VERSION, outputGzipPath = "/out/docs.tar.gz"),
        )

        val message = assertIs<DocsGenerateResult.Failed>(result).message
        assertTrue(message.contains("swiftui") && message.contains("compose"), message)
    }

    @Test
    fun designPlatformUsesBuiltInAggregation() = runTest {
        val delegate = RecordingAggregator(DocsAggregationResult.Skipped)
        val requests = mutableListOf<DesignDocsRequest>()
        val useCase = useCase(
            delegate,
            DocsPlatformsRead.NotInitialized,
            design = DesignDocsAggregator {
                requests += it
                DocsAggregationResult.Aggregated(".sdds/temp/docs", "dsbuilder-design")
            },
        )
        val command = DocsGenerateCommand(
            outputGzipPath = "/out/docs.tar.gz",
            platform = "design",
            designCoreDir = "/core",
            designLayerDir = "/layer",
            artifactVersion = "1",
        )
        val success = assertIs<DocsGenerateResult.Success>(useCase.execute(command))
        assertEquals("dsbuilder-design", success.aggregatedBy)
        assertEquals(listOf(DesignDocsRequest("/core", "/layer", "1")), requests)
        assertTrue(delegate.requests.isEmpty())
    }

    @Test
    fun designCanUseAPreparedTreeWithVersionInItsContext() = runTest {
        val delegate = RecordingAggregator(DocsAggregationResult.Skipped)
        val useCase = useCase(
            delegate,
            DocsPlatformsRead.Configured(emptyList()),
            treeContext = DocumentationPlatformContext(
                DocumentationArtifactContext("sdds-design-docs", "2026.11.30"),
                "design",
            ),
        )
        val command = DocsGenerateCommand(outputGzipPath = "/out/docs.tar.gz", platform = "design")
        for (ready in listOf(command.copy(aggregate = false), command.copy(docsDir = "/ready"))) {
            val result = assertIs<DocsGenerateResult.Success>(useCase.execute(ready))
            assertNull(result.aggregatedBy)
            assertEquals(ready.docsDir ?: ".sdds/temp/docs", result.docsDir)
        }
        assertTrue(delegate.requests.isEmpty())
    }

    @Test
    fun artifactVersionIsPassedToThePlatformTool() = runTest {
        val delegate = RecordingAggregator(DocsAggregationResult.Aggregated(".sdds/temp/docs", "ios"))
        val useCase = useCase(delegate, DocsPlatformsRead.NotInitialized)

        useCase.execute(
            DocsGenerateCommand(
                outputGzipPath = "/out/docs.tar.gz",
                platform = "swiftui",
                artifactVersion = " 0.30.0 ",
            ),
        )
        useCase.execute(DocsGenerateCommand(outputGzipPath = "/out/docs.tar.gz", platform = "swiftui"))

        assertEquals(listOf("0.30.0", null), delegate.versions)
    }

    @Test
    fun aggregatedPlatformTreeWithoutVersionFailsWithoutWriting() = runTest {
        val files = RecordingDocsFileSystem()
        val useCase = useCase(
            RecordingAggregator(DocsAggregationResult.Aggregated(".sdds/temp/docs", "android")),
            DocsPlatformsRead.NotInitialized,
            files,
        )

        val result = useCase.execute(DocsGenerateCommand(outputGzipPath = "/out/docs.tar.gz", platform = "compose"))

        assertContains(assertIs<DocsGenerateResult.Failed>(result).message, "--artifact-version")
        assertTrue(files.writes.isEmpty())
        assertTrue(!files.archiveCreated)
    }

    @Test
    fun failedDesignAggregationStopsBeforeWritingTheBundle() = runTest {
        val files = RecordingDocsFileSystem()
        val useCase = useCase(
            RecordingAggregator(DocsAggregationResult.Skipped),
            DocsPlatformsRead.NotInitialized,
            files,
            DesignDocsAggregator { DocsAggregationResult.Failed("missing design page") },
        )
        val command = DocsGenerateCommand(outputGzipPath = "/out/docs.tar.gz", platform = "design")
        assertEquals("missing design page", assertIs<DocsGenerateResult.Failed>(useCase.execute(command)).message)
        assertTrue(files.writes.isEmpty())
        assertTrue(!files.archiveCreated)
    }

    private fun useCase(
        aggregator: DocsPlatformAggregator,
        configuredPlatforms: List<TargetPlatform>,
        fileSystem: RecordingDocsFileSystem = RecordingDocsFileSystem(),
    ) = useCase(aggregator, DocsPlatformsRead.Configured(configuredPlatforms), fileSystem)

    private fun useCase(
        aggregator: DocsPlatformAggregator,
        platformsRead: DocsPlatformsRead,
        fileSystem: RecordingDocsFileSystem = RecordingDocsFileSystem(),
        design: DesignDocsAggregator = DesignDocsAggregator { error("Unexpected design aggregation") },
        treeContext: DocumentationPlatformContext? = null,
    ) = DocsGenerateUseCase(
        structureReader = object : DocsStructureReader {
            override fun readStructure(path: String) = Structure("1.0", emptyList())
        },
        platformContextReader = DocsPlatformContextReader { treeContext },
        projectContextReader = object : DocsProjectContextReader {
            override fun designSystemId() = "design-system"

            override fun platforms() = platformsRead
        },
        codec = object : DocsCodec {
            override fun serializeResolvedDocs(docs: ResolvedDocs) = "{}"

            override fun serializeManifest(manifest: Manifest) = "{}"
        },
        fileSystem = fileSystem,
        validationEngine = object : DocsValidationEngine {
            override fun validate(
                resolvedDocs: ResolvedDocs,
                manifest: Manifest,
                docsDir: String,
            ) = emptyList<Nothing>()
        },
        platformAggregator = aggregator,
        designAggregator = design,
    )
}

/**
 * Агрегатор, запоминающий запросы, чтобы проверить, когда платформенный шаг вызывается,
 * а когда его быть не должно.
 */
private class RecordingAggregator(
    private val result: DocsAggregationResult,
) : DocsPlatformAggregator {
    val requests: MutableList<Pair<TargetPlatform, String?>> = mutableListOf()
    val versions: MutableList<String?> = mutableListOf()

    override suspend fun aggregate(
        platform: TargetPlatform,
        toolOverride: String?,
        artifactVersion: String?,
    ): DocsAggregationResult {
        requests += platform to toolOverride
        versions += artifactVersion
        return result
    }
}

private class RecordingDocsFileSystem : DocsFileSystem {
    val writes: MutableList<String> = mutableListOf()
    var archiveCreated: Boolean = false
        private set

    override fun writeFile(path: String, content: String) {
        writes += path
    }

    override fun createTarGzArchive(sourceDir: String, tarGzPath: String) {
        archiveCreated = true
    }
}

private const val VERSION = "1.0.0"
