package com.dsbuilder.frontend.plugin.androidstudio.toolwindow

import androidx.compose.ui.awt.ComposePanel
import com.dsbuilder.frontend.plugin.androidstudio.theme.StudioTheme
import com.dsbuilder.frontend.plugin.androidstudio.ui.MainScreenState
import com.dsbuilder.frontend.plugin.androidstudio.ui.PluginRootScreen
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBColor
import com.intellij.ui.content.ContentFactory

/**
 * Фабрика tool window `SDDS` — встраивает Compose Desktop содержимое плагина через
 * [ComposePanel] в Swing-контент tool window.
 */
// Inherit platform defaults directly; compatibility bridges pin internal IDE methods.
@JvmDefaultWithoutCompatibility
public class SddsToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        // Отдельный Swing POPUP_LAYER обеспечивает и отрисовку, и клики над JCEF OSR.
        // OnSameCanvas остаётся ниже SwingPanel; blending на macOS не исправляет hit testing.
        System.setProperty("compose.layers.type", "COMPONENT")
        System.setProperty("compose.swing.render.on.graphics", "true")
        // Состояние навигации переживает пересоздание композиции при сворачивании/разворачивании панели.
        val mainState = MainScreenState()
        val composePanel = ComposePanel().apply {
            setContent {
                val isBrightIde = JBColor.isBright()
                StudioTheme(isBrightIde = isBrightIde) {
                    PluginRootScreen(mainState = mainState)
                }
            }
        }

        val content = ContentFactory.getInstance().createContent(composePanel, "", false)
        toolWindow.contentManager.addContent(content)
    }
}
