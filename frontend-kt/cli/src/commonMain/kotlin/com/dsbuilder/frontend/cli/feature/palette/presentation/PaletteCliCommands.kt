package com.dsbuilder.frontend.cli.feature.palette.presentation

import com.dsbuilder.frontend.cli.presentation.AnalyticsCliCommand
import com.dsbuilder.frontend.cli.presentation.PLATFORM_OPTION_HELP
import com.dsbuilder.frontend.cli.presentation.echoResult
import com.dsbuilder.frontend.cli.presentation.printPlan
import com.dsbuilder.frontend.cli.presentation.targetPlatform
import com.dsbuilder.frontend.core.domain.TargetPlatform
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteCommand
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteResult
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteUseCase
import com.dsbuilder.frontend.feature.theme.application.GeneratePaletteCommand
import com.dsbuilder.frontend.feature.theme.application.GeneratePaletteUseCase
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.help
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.command.SuspendingCliktCommand as CliktCommand

/** Command group `palette`. */
internal class PaletteCliCommand(
    fetchCommand: PaletteFetchCliCommand,
    generateCommand: PaletteGenerateCliCommand,
) : CliktCommand(name = "palette") {
    init {
        subcommands(fetchCommand, generateCommand)
    }

    override fun help(context: Context): String = "Fetch and generate the design system palette."

    override suspend fun run(): Unit = Unit
}

/** Presentation command для `dsbuilder palette fetch`. */
internal class PaletteFetchCliCommand(
    private val fetchPaletteUseCase: FetchPaletteUseCase,
) : AnalyticsCliCommand(name = "fetch", operation = "palette fetch") {
    private val apiKey: String? by option("--api-key")
    private val designSystem: String? by option("--design-system")
    private val destination: String? by option("--destination")
        .help("Local directory for a new .sdds when using a design-system link.")
    private val tenant: String? by option("--tenant")
        .help("Theme (id, name or alias) whose palette to fetch; overrides palette.tenant in .sdds/config.json.")
    private val colorSpace: String? by option("--color-space", metavar = "hex|oklch")
        .help(
            "Color space of the base palette for this run: hex (default) or oklch; not saved to " +
                ".sdds/config.json. Theme palettes are hex only.",
        )

    override suspend fun runOperation() {
        val result = run {
            fetchPaletteUseCase.execute(
                FetchPaletteCommand(
                    apiKeyOverride = apiKey,
                    apiUrlOverride = null,
                    designSystemUri = designSystem,
                    destinationDirectory = destination,
                    tenant = tenant,
                    colorSpace = colorSpace,
                ),
            )
        }
        when (result) {
            is FetchPaletteResult.Fetched -> echo(result.render())
            // `palette fetch` пропуск не запрашивает; ветка нужна только для полноты `when`.
            is FetchPaletteResult.Skipped -> echo(result.message)
            is FetchPaletteResult.Failed -> {
                echo(result.message)
                throw ProgramResult(statusCode = 1)
            }
        }
    }

    override fun help(context: Context): String =
        "Fetch the palette into .sdds/palette/colors.json: the theme from palette.tenant or --tenant, " +
            "otherwise the base palette in the color space from --color-space (hex by default)."
}

/** Presentation command для `dsbuilder palette generate`. */
internal class PaletteGenerateCliCommand(
    private val generatePaletteUseCase: GeneratePaletteUseCase,
) : AnalyticsCliCommand(name = "generate", operation = "palette generate") {
    private val platform: TargetPlatform? by option("--platform").targetPlatform().help(PLATFORM_OPTION_HELP)

    private val output: String? by option("--output")
        .help("Directory for the generated palette; the platform tool decides when omitted.")

    private val tool: String? by option("--tool")
        .help("Path to the platform tool; overrides toolchain discovery.")

    private val passthrough: List<String> by argument("[-- <tool args>]")
        .multiple()

    override suspend fun runOperation() {
        val result = generatePaletteUseCase.execute(
            GeneratePaletteCommand(
                platform = platform,
                output = output,
                passthrough = passthrough,
                toolOverride = tool,
            ),
            onPlan = ::printPlan,
        )

        echoResult(result)
    }

    override fun help(context: Context): String =
        "Generate palette code from .sdds/palette/colors.json with the platform tool."
}

/** Печатает результат загрузки палитры; общий для `palette fetch` и `ds fetch`. */
internal fun FetchPaletteResult.Fetched.render(): String = """
    Palette: $source (${colorSpace.wireValue})
    Groups: $groupCount
    Written to: $path
    Status: palette fetched
""".trimIndent()
