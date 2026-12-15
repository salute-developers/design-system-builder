package com.dsbuilder.frontend.cli

import com.dsbuilder.frontend.core.application.ClientRuntime
import com.dsbuilder.frontend.core.auth.EnvironmentReader
import com.dsbuilder.frontend.core.domain.TargetPlatform
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClient
import com.dsbuilder.frontend.core.network.AuthenticatedHttpClientFactory
import com.dsbuilder.frontend.core.network.AuthenticatedHttpResult
import com.dsbuilder.frontend.core.platform.ToolchainId
import com.dsbuilder.frontend.core.process.ProcessRequest
import com.dsbuilder.frontend.core.process.ProcessResult
import com.dsbuilder.frontend.core.process.ProcessRunner
import com.dsbuilder.frontend.core.workspace.WorkspaceFileSystem
import kotlinx.coroutines.test.runTest
import okio.BufferedSink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Команды делегирования: help не требует ни проекта, ни инструментов, а запуск без
 * установленного инструмента отказывает детерминированно и ничего не запускает.
 */
class PlatformCommandsCliTest {
    @Test
    fun localGenerationUsesSavedCoreAWithUnreleasedCoreBAndNeverCallsTheServer() = runTest {
        val snapshot = """{"coreReleases":[{"libraryId":"uikit-compose","version":"A"}]}"""
        val files = RecordingFileSystem(
            mapOf(
                "/repo/.sdds/config.json" to CONFIG_JSON.replace("swiftui", "compose"),
                "/repo/.sdds/components/core-context.json" to snapshot,
                "/repo/.sdds/components/button_config.json" to "{}",
                "/repo/gradlew" to "",
                "/repo/gradle/libs.versions.toml" to "core = \"B-SNAPSHOT\"",
            ),
        )
        val started = mutableListOf<ProcessRequest>()
        var requests = 0
        val result = cli(
            files,
            ProcessRunner {
                started += it
                if ("generateComposeComponents" in it.args) {
                    assertEquals(snapshot, files.readText("/repo/.sdds/components/core-context.json"))
                }
                ProcessResult(0, "")
            },
            environment = mapOf("DSBUILDER_API_URL" to "https://unavailable.invalid"),
            onHttpRequest = { requests++ },
        ).execute(listOf("components", "generate"))
        assertEquals(0, result.exitCode, result.output)
        assertEquals(1, started.count { "generateComposeComponents" in it.args })
        assertEquals(0, requests)
        assertTrue(files.writes.isEmpty(), "generation must not refresh the saved snapshot")
        assertEquals("core = \"B-SNAPSHOT\"", files.readText("/repo/gradle/libs.versions.toml"))
    }

    @Test
    fun rootHelpListsToolchain() = runTest {
        val result = cli().execute(listOf("--help"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("toolchain"), result.output)
    }

    @Test
    fun themeHelpListsGenerate() = runTest {
        val result = cli().execute(listOf("theme", "--help"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("generate"), result.output)
    }

    @Test
    fun componentsHelpListsGenerate() = runTest {
        val result = cli().execute(listOf("components", "--help"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("generate"), result.output)
    }

    @Test
    fun generateHelpListsPlatformOutputAndTool() = runTest {
        listOf(listOf("theme", "generate", "--help"), listOf("components", "generate", "--help")).forEach { args ->
            val result = cli().execute(args)

            assertEquals(0, result.exitCode, result.output)
            listOf("--platform", "--output", "--tool")
                .forEach { assertTrue(result.output.contains(it), "$it отсутствует в help:\n${result.output}") }
        }
    }

    @Test
    fun docsGenerateHelpOffersReadyTreeAndAggregationSwitch() = runTest {
        val result = cli().execute(listOf("docs", "generate", "--help"))

        assertEquals(0, result.exitCode, result.output)
        listOf(
            "--docs-dir",
            "--no-aggregate",
            "--platform",
            "--tool",
            "--design-core",
            "--design-layer",
            "--artifact-version",
        )
            .forEach { assertTrue(result.output.contains(it), "$it отсутствует в help:\n${result.output}") }
    }

    @Test
    fun docsGenerateRejectsDesignOptionsForCompose() = runTest {
        for (option in listOf("--design-core", "--design-layer", "--artifact-version")) {
            val result = cli().execute(listOf("docs", "generate", "--platform", "compose", option, "value"))
            assertEquals(1, result.exitCode, result.output)
            assertTrue(result.output.contains("$option requires --platform design"), result.output)
        }
    }

    @Test
    fun initHelpOffersPlatform() = runTest {
        val result = cli().execute(listOf("init", "--help"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("--platform"), result.output)
    }

    @Test
    fun unknownPlatformIsRejectedByTheOptionItself() = runTest {
        val fileSystem = RecordingFileSystem()

        val result = cli(fileSystem).execute(listOf("theme", "generate", "--platform", "ios"))

        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("swiftui"), result.output)
        assertTrue(fileSystem.reads.isEmpty(), "прочитаны файлы: ${fileSystem.reads}")
    }

    @Test
    fun generateWithoutInstalledToolFailsWithoutRunningAnything() = runTest {
        val fileSystem = RecordingFileSystem(
            files = mapOf(
                "/repo/.sdds/config.json" to CONFIG_JSON,
            ),
        )
        val started = mutableListOf<ProcessRequest>()

        val result = cli(
            fileSystem,
            ProcessRunner {
                started += it
                ProcessResult(0, "")
            },
        )
            .execute(listOf("theme", "generate"))

        assertEquals(1, result.exitCode)
        // Платформа взята из config, делегат найден, но инструмента на машине нет.
        assertTrue(result.output.contains("dsbuilder-ios was not found"), result.output)
        assertTrue(result.output.contains("--tool"), result.output)
        assertTrue(started.isEmpty(), "запущен процесс без установленного инструмента")
    }

    @Test
    fun dsHelpListsFetchAndGenerate() = runTest {
        val root = cli().execute(listOf("--help"))
        val ds = cli().execute(listOf("ds", "--help"))

        assertTrue(root.output.contains("ds"), root.output)
        assertTrue(ds.output.contains("fetch") && ds.output.contains("generate"), ds.output)
    }

    @Test
    fun dsGenerateRunsTheWebDesignSystemScriptOnce() = runTest {
        val fileSystem = RecordingFileSystem(
            files = mapOf(
                "/repo/.sdds/config.json" to CONFIG_JSON.replace("swiftui", "react"),
                "/repo/js/cli/package.json" to "{}",
                "/usr/bin/npm" to "",
            ),
        )
        val started = mutableListOf<ProcessRequest>()

        val result = cli(
            fileSystem,
            ProcessRunner {
                started += it
                ProcessResult(0, "")
            },
            environment = mapOf("DSBUILDER_WEB_TOOL" to "/repo/js/cli", "PATH" to "/usr/bin"),
        ).execute(listOf("ds", "generate", "--output", "/repo/web", "--", "--package"))

        assertEquals(0, result.exitCode, result.output)
        // Тема и компоненты — один запуск: с `--package` он собирает один пакет, а не два.
        // Первый процесс — проверка инструмента (`npm --version`), второй — сама генерация.
        assertEquals(
            listOf("run", "generate:ds", "--", "--sdds", "/repo/.sdds", "--out", "/repo/web", "--package"),
            started.single { it.args != listOf("--version") }.args,
        )
    }

    @Test
    fun dsGenerateForSwiftUiRunsThemeThenComponentsGeneration() = runTest {
        val fileSystem = RecordingFileSystem(
            files = mapOf(
                "/repo/.sdds/config.json" to CONFIG_JSON,
                "/tools/dsbuilder-ios" to "",
            ),
        )
        val started = mutableListOf<ProcessRequest>()

        val result = cli(
            fileSystem,
            ProcessRunner {
                started += it
                ProcessResult(0, "")
            },
            environment = mapOf("DSBUILDER_IOS_TOOL" to "/tools/dsbuilder-ios"),
        ).execute(listOf("ds", "generate"))

        assertEquals(0, result.exitCode, result.output)
        assertEquals(
            listOf(
                listOf("theme", "generate", "--sdds", "/repo/.sdds"),
                listOf("components", "generate", "--sdds", "/repo/.sdds"),
            ),
            started.map { it.args }.filter { it != listOf("--version") },
        )
    }

    @Test
    fun compositionRootRegistersTheIosDelegateForSwiftUiOnly() = runTest {
        val registry = cli().platformDelegateRegistry()

        assertEquals(ToolchainId("ios"), registry.forPlatform(TargetPlatform.SWIFT_UI)?.toolchain)
    }

    @Test
    fun compositionRootRegistersTheAndroidDelegateForComposeAndAndroidView() = runTest {
        val registry = cli().platformDelegateRegistry()

        assertEquals(
            setOf(ToolchainId("ios"), ToolchainId("android"), ToolchainId("web")),
            registry.all.map { it.toolchain }.toSet(),
        )
        assertEquals(ToolchainId("android"), registry.forPlatform(TargetPlatform.COMPOSE)?.toolchain)
        assertEquals(ToolchainId("android"), registry.forPlatform(TargetPlatform.ANDROID_VIEW)?.toolchain)
    }

    @Test
    fun compositionRootRegistersTheWebDelegateForReact() = runTest {
        val registry = cli().platformDelegateRegistry()

        assertEquals(ToolchainId("web"), registry.forPlatform(TargetPlatform.REACT)?.toolchain)
    }

    @Test
    fun compositionRootRegistersTheIosAndWebInstallers() = runTest {
        val registry = cli().toolchainInstallerRegistry()

        assertEquals(listOf(ToolchainId("ios"), ToolchainId("web")), registry.all.map { it.toolchain })
        assertNull(registry.forToolchain(ToolchainId("android")))
    }

    @Test
    fun toolchainInstallWebInstallsTheGeneratorIntoTheUserDirectory() = runTest {
        val generator = "/home/me/.dsbuilder/toolchains/web/bin/dsbuilder-web-generator"
        val fileSystem = RecordingFileSystem(files = mapOf("/usr/bin/npm" to "", generator to ""))
        val started = mutableListOf<ProcessRequest>()

        val result = cli(
            fileSystem,
            ProcessRunner {
                started += it
                ProcessResult(0, if (it.args == listOf("--version")) "0.1.0\n" else "")
            },
            environment = mapOf("PATH" to "/usr/bin", "HOME" to "/home/me"),
        ).execute(listOf("toolchain", "install", "web"))

        assertEquals(0, result.exitCode, result.output)
        // Глобальный prefix npm часто принадлежит root: генератор ставится в каталог пользователя.
        assertEquals(
            listOf(
                "install",
                "--global",
                "--prefix",
                "/home/me/.dsbuilder/toolchains/web",
                "@sddsjs/design-system-builder-generator@latest",
            ),
            started.first().args,
        )
        assertTrue(result.output.contains("Installed web 0.1.0 at $generator"), result.output)
    }

    @Test
    fun toolchainInstallRefusesAToolchainItCannotInstall() = runTest {
        val result = cli().execute(listOf("toolchain", "install", "android"))

        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("android") && result.output.contains("ios"), result.output)
    }

    @Test
    fun toolchainListShowsWhatTheClientCanDrive() = runTest {
        val result = cli().execute(listOf("toolchain", "list"))

        assertEquals(0, result.exitCode, result.output)
        assertTrue(result.output.contains("Toolchain: ios"), result.output)
        assertTrue(result.output.contains("swiftui"), result.output)
        assertTrue(result.output.contains("theme generation"), result.output)
    }

    @Test
    fun toolchainDoctorFailsWhenTheToolIsNotInstalled() = runTest {
        val result = cli().execute(listOf("toolchain", "doctor"))

        // Непригодный инструмент — ненулевой код: в CI это единственный сигнал.
        assertEquals(1, result.exitCode, result.output)
        assertTrue(result.output.contains("Status: missing"), result.output)
        assertTrue(result.output.contains("dsbuilder-ios was not found"), result.output)
    }

    @Test
    fun toolchainDoctorChecksOnlyTheWebToolchainForReact() = runTest {
        val result = cli().execute(listOf("toolchain", "doctor", "--platform", "react"))

        // Каталог web-генератора не задан: отказ приходит от doctor'а делегата и подсказывает, как его задать.
        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("Toolchain: web"), result.output)
        assertTrue(result.output.contains("DSBUILDER_WEB_TOOL"), result.output)
    }

    @Test
    fun toolchainDoctorChecksOnlyTheAndroidToolchainForCompose() = runTest {
        val result = cli().execute(listOf("toolchain", "doctor", "--platform", "compose"))

        // Инструмент недоступен в тестовом окружении (нет реального gradlew), но toolchain для
        // compose теперь зарегистрирован — отказ приходит от doctor'а, а не от отсутствия делегата.
        assertEquals(1, result.exitCode)
        assertTrue(result.output.contains("Toolchain: android"), result.output)
        assertTrue(result.output.contains("Status: missing"), result.output)
    }

    @Test
    fun hostsWithoutIosRegisterOnlyAndroidAndWeb() = runTest {
        val client = cli(supportsIos = false)
        assertNull(client.platformDelegateRegistry().forPlatform(TargetPlatform.SWIFT_UI))
        assertEquals(
            setOf(ToolchainId("android"), ToolchainId("web")),
            client.platformDelegateRegistry().all.map { it.toolchain }.toSet(),
        )
        assertEquals(listOf(ToolchainId("web")), client.toolchainInstallerRegistry().all.map { it.toolchain })
        val result = client.execute(listOf("toolchain", "list"))
        assertEquals(0, result.exitCode, result.output)
        assertTrue(!result.output.contains("Toolchain: ios"), result.output)
    }

    private fun cli(
        fileSystem: WorkspaceFileSystem = RecordingFileSystem(),
        processRunner: ProcessRunner = ProcessRunner { ProcessResult(exitCode = 0, output = "") },
        environment: Map<String, String> = emptyMap(),
        supportsIos: Boolean = true,
        onHttpRequest: () -> Unit = {},
    ) = DsBuilderCli(
        ClientRuntime(
            fileSystem = fileSystem,
            supportsIosToolchain = supportsIos,
            environmentReader = EnvironmentReader { name ->
                if (name == "DSBUILDER_ANALYTICS_DISABLED") "1" else environment[name]
            },
            httpClientFactory = object : AuthenticatedHttpClientFactory {
                override fun create(apiUrl: String, apiKey: String): AuthenticatedHttpClient =
                    object : AuthenticatedHttpClient {
                        override suspend fun get(path: String): AuthenticatedHttpResult =
                            AuthenticatedHttpResult.Failure("unexpected").also { onHttpRequest() }

                        override suspend fun post(path: String, body: String): AuthenticatedHttpResult =
                            AuthenticatedHttpResult.Failure("unexpected").also { onHttpRequest() }
                    }
            },
            processRunner = processRunner,
        ),
    )
}

private val CONFIG_JSON = """
    {
      "projectId": "project-a",
      "designSystemId": "ds-a",
      "credential": { "type": "env", "name": "DSBUILDER_API_KEY" },
      "platforms": ["swiftui"]
    }
""".trimIndent()

/**
 * Файловая система, запоминающая обращения: help и ошибки ввода не должны читать файлы.
 */
private class RecordingFileSystem(
    private val files: Map<String, String> = emptyMap(),
) : WorkspaceFileSystem {
    val reads: MutableList<String> = mutableListOf()
    val writes: MutableList<String> = mutableListOf()

    override fun currentWorkingDirectory(): String = "/repo"

    override fun parent(path: String): String? = path.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }

    override fun resolve(parent: String, child: String): String = "${parent.trimEnd('/')}/$child"

    override fun absolutePath(path: String): String =
        if (path.startsWith("/")) path else "${currentWorkingDirectory()}/$path"

    override fun exists(path: String): Boolean {
        reads += path
        return path in files
    }

    override fun isDirectory(path: String): Boolean = false

    override fun createDirectories(path: String) = Unit

    override fun listFiles(path: String): List<String> = emptyList()

    override fun readText(path: String): String {
        reads += path
        return files[path].orEmpty()
    }

    override fun readBytes(path: String): ByteArray = byteArrayOf()

    override fun writeText(path: String, text: String) { writes += path }

    override fun writeBytes(path: String, bytes: ByteArray) { writes += path }

    override fun sink(path: String): BufferedSink = okio.Buffer()

    override fun deleteFile(path: String) = Unit
}
