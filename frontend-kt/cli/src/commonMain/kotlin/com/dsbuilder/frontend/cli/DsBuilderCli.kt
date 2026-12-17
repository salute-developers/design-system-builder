package com.dsbuilder.frontend.cli

import com.dsbuilder.frontend.cli.di.cliModule
import com.dsbuilder.frontend.cli.di.platformDelegatesModule
import com.dsbuilder.frontend.cli.feature.auth.di.authCliPresentationModule
import com.dsbuilder.frontend.cli.feature.components.di.componentsCliPresentationModule
import com.dsbuilder.frontend.cli.feature.docs.di.docsCliPresentationModule
import com.dsbuilder.frontend.cli.feature.ds.di.dsCliPresentationModule
import com.dsbuilder.frontend.cli.feature.icons.di.iconsCliPresentationModule
import com.dsbuilder.frontend.cli.feature.init.di.initCliPresentationModule
import com.dsbuilder.frontend.cli.feature.init.presentation.InitSelectionMenu
import com.dsbuilder.frontend.cli.feature.init.presentation.MordantInitSelectionMenu
import com.dsbuilder.frontend.cli.feature.mcp.di.mcpCliPresentationModule
import com.dsbuilder.frontend.cli.feature.palette.di.paletteCliPresentationModule
import com.dsbuilder.frontend.cli.feature.previewplugin.di.previewPluginCliPresentationModule
import com.dsbuilder.frontend.cli.feature.status.di.statusCliPresentationModule
import com.dsbuilder.frontend.cli.feature.theme.di.themeCliPresentationModule
import com.dsbuilder.frontend.cli.feature.toolchain.di.toolchainCliPresentationModule
import com.dsbuilder.frontend.cli.presentation.RootCliCommand
import com.dsbuilder.frontend.core.analytics.Analytics
import com.dsbuilder.frontend.core.application.ClientRuntime
import com.dsbuilder.frontend.core.application.coreApplicationModule
import com.dsbuilder.frontend.core.auth.CredentialStoreLockException
import com.dsbuilder.frontend.core.platform.PlatformDelegateRegistry
import com.dsbuilder.frontend.core.platform.ToolchainInstallerRegistry
import com.dsbuilder.frontend.core.platform.corePlatformModule
import com.dsbuilder.frontend.feature.auth.authApplicationModule
import com.dsbuilder.frontend.feature.components.componentsApplicationModule
import com.dsbuilder.frontend.feature.docs.docsApplicationModule
import com.dsbuilder.frontend.feature.ds.dsApplicationModule
import com.dsbuilder.frontend.feature.init.initApplicationModule
import com.dsbuilder.frontend.feature.projects.projectsApplicationModule
import com.dsbuilder.frontend.feature.status.statusApplicationModule
import com.dsbuilder.frontend.feature.theme.themeApplicationModule
import com.dsbuilder.frontend.feature.toolchain.toolchainApplicationModule
import com.github.ajalt.clikt.command.parse
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.obj
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.Terminal
import com.github.ajalt.mordant.terminal.TerminalRecorder
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/**
 * Результат обработки CLI-вызова `dsbuilder`.
 *
 * @property exitCode код завершения процесса.
 * @property output текст, который нужно вывести пользователю.
 */
public data class CliResult(
    public val exitCode: Int,
    public val output: String,
)

/**
 * Composition root CLI-приложения `dsbuilder`.
 */
public class DsBuilderCli(
    private val runtime: ClientRuntime = defaultClientRuntime(),
    private val initMenu: InitSelectionMenu? = null,
    private val analyticsFactory: ((String, Set<String>) -> Analytics)? = null,
) {
    /**
     * Обрабатывает аргументы CLI и возвращает детерминированный результат.
     *
     * @param args аргументы командной строки без имени исполняемого файла.
     * @return результат обработки вызова.
     */
    public suspend fun execute(args: List<String>): CliResult {
        rejectSecretArgument(args)?.let { message ->
            runtime.close()
            return CliResult(exitCode = 1, output = message)
        }
        rejectPasswordArgument(args)?.let { message ->
            runtime.close()
            return CliResult(exitCode = 1, output = message)
        }

        return withAnalytics { it.executeForResult(args) }
    }

    /**
     * Executes the CLI against the real process terminal.
     *
     * This path is used by installed entrypoints so Clikt prompts can read real stdin.
     */
    public suspend fun executeInteractive(args: List<String>): Int {
        rejectSecretArgument(args)?.let { message ->
            println(message)
            runtime.close()
            return 1
        }
        rejectPasswordArgument(args)?.let { message ->
            println(message)
            runtime.close()
            return 1
        }

        return withAnalytics { it.executeDirectly(args) }
    }

    private suspend inline fun <T> withAnalytics(block: (RootCliCommand) -> T): T {
        val session = analyticsFactory?.let { CliAnalyticsSession(it) }
            ?: defaultAnalyticsSession(runtime.environmentReader, consent = runtime.analyticsConsent)
        try {
            val command = rootCommand()
            command.subcommands(
                com.dsbuilder.frontend.cli.presentation.AnalyticsSettingsCliCommand(runtime.analyticsConsent),
            )
            command.configureContext { obj = session }
            return block(command)
        } finally {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { session.finish() }
            } finally { runtime.close() }
        }
    }

    private fun rootCommand(): RootCliCommand {
        val koin = koinApplication {
            modules(
                coreApplicationModule(runtime),
                projectsApplicationModule(),
                module {
                    single<InitSelectionMenu> { initMenu ?: MordantInitSelectionMenu(runtime.environmentReader) }
                },
                corePlatformModule(),
                platformDelegatesModule(),
                authApplicationModule(),
                authCliPresentationModule(),
                docsApplicationModule(),
                docsCliPresentationModule(),
                initApplicationModule(),
                initCliPresentationModule(),
                mcpCliPresentationModule(),
                statusApplicationModule(),
                statusCliPresentationModule(),
                themeApplicationModule(),
                themeCliPresentationModule(),
                paletteCliPresentationModule(),
                componentsApplicationModule(),
                componentsCliPresentationModule(),
                previewPluginCliPresentationModule(),
                iconsCliPresentationModule(),
                dsApplicationModule(),
                dsCliPresentationModule(),
                toolchainApplicationModule(),
                toolchainCliPresentationModule(),
                cliModule(),
            )
            modules(platformModules(runtime.supportsIosToolchain))
        }.koin

        return koin.get()
    }

    /**
     * Возвращает реестр платформенных делегатов, собранный тем же composition root, что и команды.
     *
     * Нужен тестам composition root и будущим клиентам, которым важен состав делегатов,
     * а не разбор CLI-аргументов.
     */
    public fun platformDelegateRegistry(): PlatformDelegateRegistry =
        koinApplication {
            modules(
                coreApplicationModule(runtime),
                platformDelegatesModule(),
            )
            modules(platformModules(runtime.supportsIosToolchain))
        }.koin.get()

    /**
     * Возвращает реестр установщиков, собранный тем же composition root, что и команды.
     */
    public fun toolchainInstallerRegistry(): ToolchainInstallerRegistry =
        koinApplication {
            modules(
                coreApplicationModule(runtime),
                platformDelegatesModule(),
            )
            modules(platformModules(runtime.supportsIosToolchain))
        }.koin.get()
}

/** Секрет служебной учётки передаётся только через окружение: аргумент попал бы в историю оболочки и в логи. */
private fun rejectSecretArgument(args: List<String>): String? =
    if (args.any { it == "--client-secret" || it.startsWith("--client-secret=") }) {
        "Error: the client secret must be passed through DSBUILDER_CLIENT_SECRET and cannot be a command-line argument."
    } else {
        null
    }

private fun rejectPasswordArgument(args: List<String>): String? {
    val loginIndex = args.indexOfFirst { it == "login" }
    val isAuthLogin = loginIndex > 0 && args.take(loginIndex).contains("auth")
    if (!isAuthLogin) return null

    val hasPasswordArg = args.any { it == "--password" || it.startsWith("--password=") }
    return if (hasPasswordArg) {
        "Error: password login was removed; use auth login to open the system browser."
    } else {
        null
    }
}

private suspend fun RootCliCommand.executeForResult(args: List<String>): CliResult {
    var exitCode = 0
    val recorder = TerminalRecorder(AnsiLevel.NONE)

    configureContext {
        terminal = Terminal(
            theme = terminal.theme,
            tabWidth = terminal.tabWidth,
            terminalInterface = recorder,
        )
    }

    try {
        parse(args)
    } catch (error: CliktError) {
        echoFormattedHelp(error)
        exitCode = error.statusCode
    } catch (error: CredentialStoreLockException) {
        echo(error.message)
        exitCode = 1
    }

    return CliResult(
        exitCode = exitCode,
        output = recorder.output().trimEnd(),
    )
}

private suspend fun RootCliCommand.executeDirectly(args: List<String>): Int {
    var exitCode = 0
    try {
        parse(args)
    } catch (error: CliktError) {
        echoFormattedHelp(error)
        exitCode = error.statusCode
    } catch (error: CredentialStoreLockException) {
        echo(error.message)
        exitCode = 1
    }
    return exitCode
}
