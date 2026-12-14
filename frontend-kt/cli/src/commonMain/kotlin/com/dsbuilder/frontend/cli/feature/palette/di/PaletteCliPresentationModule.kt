package com.dsbuilder.frontend.cli.feature.palette.di

import com.dsbuilder.frontend.cli.feature.palette.presentation.PaletteCliCommand
import com.dsbuilder.frontend.cli.feature.palette.presentation.PaletteFetchCliCommand
import com.dsbuilder.frontend.cli.feature.palette.presentation.PaletteGenerateCliCommand
import com.dsbuilder.frontend.feature.theme.application.FetchPaletteUseCase
import com.dsbuilder.frontend.feature.theme.application.GeneratePaletteUseCase
import org.koin.core.module.Module
import org.koin.dsl.module
import com.github.ajalt.clikt.command.SuspendingCliktCommand as CliktCommand

/**
 * Создает Koin module для presentation-слоя команд `palette` в `:cli`.
 */
public fun paletteCliPresentationModule(): Module = module {
    single { PaletteFetchCliCommand(get<FetchPaletteUseCase>()) }
    single { PaletteGenerateCliCommand(get<GeneratePaletteUseCase>()) }
    single {
        PaletteCliCommand(
            fetchCommand = get<PaletteFetchCliCommand>(),
            generateCommand = get<PaletteGenerateCliCommand>(),
        )
    }
    single<CliktCommand> { get<PaletteCliCommand>() }
}
