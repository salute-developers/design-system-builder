package com.dsbuilder.frontend.cli.feature.ds.presentation

import com.dsbuilder.frontend.cli.feature.components.presentation.render
import com.dsbuilder.frontend.cli.feature.palette.presentation.render
import com.dsbuilder.frontend.cli.feature.theme.presentation.render
import com.dsbuilder.frontend.cli.presentation.AnalyticsCliCommand
import com.dsbuilder.frontend.cli.presentation.targetPlatform
import com.dsbuilder.frontend.core.domain.TargetPlatform
import com.dsbuilder.frontend.feature.components.application.ComponentDestination
import com.dsbuilder.frontend.feature.components.application.FetchComponentsCommand
import com.dsbuilder.frontend.feature.components.application.FetchComponentsResult
import com.dsbuilder.frontend.feature.components.application.FetchComponentsUseCase
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteCommand
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteResult
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteUseCase
import com.dsbuilder.frontend.feature.theme.application.FetchThemesCommand
import com.dsbuilder.frontend.feature.theme.application.FetchThemesResult
import com.dsbuilder.frontend.feature.theme.application.FetchThemesUseCase
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.parameters.options.help
import com.github.ajalt.clikt.parameters.options.option

/**
 * Presentation command для `dsbuilder ds fetch`: `theme fetch`, затем `components fetch`, затем `palette fetch`.
 *
 * Своего use case нет: загрузки принадлежат фичам `theme` и `components`, которые не зависят друг
 * от друга, а склеить вызовы может только presentation. Все загрузки получают одни и те же опции
 * контекста и ключа и границу чтения, выбранную темой; при отказе темы остальное не загружается.
 * Палитра — последним шагом: её ошибка даёт код 1, но записанные тема и компоненты остаются.
 * Аргументы палитры (`--color-space` и его сочетание с `palette.tenant`) проверяются до первой загрузки.
 * Без входа и без `--color-space` базовая палитра пропускается с кодом 0: анонимный `ds fetch` публичной ДС
 * в CI не должен падать из-за палитры, которой нужен вход. Явный `--color-space` — просьба загрузить палитру,
 * и тогда отказ без входа остаётся ошибкой.
 */
internal class DsFetchCliCommand(
    private val fetchThemesUseCase: FetchThemesUseCase,
    private val fetchComponentsUseCase: FetchComponentsUseCase,
    private val fetchPaletteUseCase: FetchPaletteUseCase,
) : AnalyticsCliCommand(name = "fetch", operation = "ds fetch") {
    private val apiKey: String? by option("--api-key")
    private val designSystem: String? by option("--design-system")
    private val platform: TargetPlatform? by option("--platform").targetPlatform()
        .help(
            "Target platform; taken from .sdds/config.json when omitted. " +
                "react also fetches the web adapter into .sdds/web/web-adapter.json.",
        )
    private val destination: String? by option("--destination")
        .help("Local directory for a new .sdds when using a design-system link (theme and palette).")
    private val to: String? by option("--to")
        .help("Directory of the component package; required with a design-system link without local config.")
    private val colorSpace: String? by option("--color-space", metavar = "hex|oklch")
        .help(
            "Color space of the base palette for this run: hex (default) or oklch; not saved to " +
                ".sdds/config.json. Theme palettes (palette.tenant) are hex only. Without sign-in the base " +
                "palette is skipped unless this option is given; with it, sign-in is required.",
        )

    override suspend fun runOperation() {
        val paletteCommand = FetchPaletteCommand(
            apiKeyOverride = apiKey,
            apiUrlOverride = null,
            designSystemUri = designSystem,
            destinationDirectory = destination,
            colorSpace = colorSpace,
            skipBaseWithoutSignIn = colorSpace == null,
        )
        fetchPaletteUseCase.validate(paletteCommand)?.let { message ->
            echo(message)
            throw ProgramResult(statusCode = 1)
        }
        val themes = run {
            fetchThemesUseCase.execute(
                FetchThemesCommand(
                    apiKeyOverride = apiKey,
                    apiUrlOverride = null,
                    designSystemUri = designSystem,
                    destinationDirectory = destination,
                ),
            )
        }
        when (themes) {
            is FetchThemesResult.Fetched -> echo(themes.render())
            is FetchThemesResult.Failed -> {
                echo(themes.message)
                throw ProgramResult(statusCode = 1)
            }
        }

        val components = run {
            fetchComponentsUseCase.execute(
                FetchComponentsCommand(
                    destination = ComponentDestination(directory = to),
                    apiKeyOverride = apiKey,
                    apiUrlOverride = null,
                    designSystemUri = designSystem,
                    platform = platform,
                    readContext = (themes as? FetchThemesResult.Fetched)?.readContext,
                ),
            )
        }
        echo("")
        components.source?.let { echo(it.render()) }
        when (components) {
            is FetchComponentsResult.Fetched -> echo(components.render())
            is FetchComponentsResult.Failed -> {
                echo(components.message)
                throw ProgramResult(statusCode = 1)
            }
        }

        fetchPalette(paletteCommand.copy(readContext = (themes as? FetchThemesResult.Fetched)?.readContext))
    }

    private suspend fun fetchPalette(command: FetchPaletteCommand) {
        val palette = run { fetchPaletteUseCase.execute(command) }
        echo("")
        when (palette) {
            is FetchPaletteResult.Fetched -> echo(palette.render())
            is FetchPaletteResult.Skipped -> echo(palette.message)
            is FetchPaletteResult.Failed -> {
                echo(palette.message)
                throw ProgramResult(statusCode = 1)
            }
        }
    }

    override fun help(context: Context): String =
        "Fetch the theme, the component configurations and the palette of the design system: " +
            "theme fetch, components fetch, then palette fetch."
}
