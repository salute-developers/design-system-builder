package com.dsbuilder.frontend.cli.di

import com.dsbuilder.frontend.cli.feature.auth.presentation.AuthCliCommand
import com.dsbuilder.frontend.cli.feature.components.presentation.ComponentsCliCommand
import com.dsbuilder.frontend.cli.feature.docs.presentation.DocsCliCommand
import com.dsbuilder.frontend.cli.feature.ds.presentation.DsCliCommand
import com.dsbuilder.frontend.cli.feature.icons.presentation.IconsCliCommand
import com.dsbuilder.frontend.cli.feature.init.presentation.InitCliCommand
import com.dsbuilder.frontend.cli.feature.mcp.presentation.McpCliCommand
import com.dsbuilder.frontend.cli.feature.palette.presentation.PaletteCliCommand
import com.dsbuilder.frontend.cli.feature.previewplugin.presentation.PreviewPluginCliCommand
import com.dsbuilder.frontend.cli.feature.status.presentation.StatusCliCommand
import com.dsbuilder.frontend.cli.feature.theme.presentation.ThemeCliCommand
import com.dsbuilder.frontend.cli.feature.toolchain.presentation.ToolchainCliCommand
import com.dsbuilder.frontend.cli.presentation.RootCliCommand
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Создает Koin module для root CLI presentation.
 */
public fun cliModule(): Module = module {
    single {
        val initCommand = get<InitCliCommand>()
        val authCommand = get<AuthCliCommand>()
        val statusCommand = get<StatusCliCommand>()
        val themeCommand = get<ThemeCliCommand>()
        val componentsCommand = get<ComponentsCliCommand>()
        val paletteCommand = get<PaletteCliCommand>()
        val dsCommand = get<DsCliCommand>()
        val docsCommand = get<DocsCliCommand>()
        val toolchainCommand = get<ToolchainCliCommand>()
        val mcpCommand = get<McpCliCommand>()
        val previewPluginCommand = get<PreviewPluginCliCommand>()
        val iconsCommand = get<IconsCliCommand>()

        RootCliCommand(
            cliktSubcommands = listOf(
                initCommand,
                authCommand,
                statusCommand,
                themeCommand,
                componentsCommand,
                paletteCommand,
                dsCommand,
                docsCommand,
                toolchainCommand,
                mcpCommand,
                previewPluginCommand,
                iconsCommand,
            ),
        )
    }
}
