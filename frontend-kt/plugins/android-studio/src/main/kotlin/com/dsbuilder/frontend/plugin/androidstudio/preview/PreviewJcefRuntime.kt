package com.dsbuilder.frontend.plugin.androidstudio.preview

import com.intellij.ui.jcef.JBCefApp

internal val jcefRuntimeHelp: String = """
Превью недоступно: среда запуска IDE не поддерживает встроенный браузер JCEF, необходимый для отображения компонентов.

Чтобы включить превью:
1. Откройте Help → Find Action.
2. Найдите действие Choose Boot Java Runtime for the IDE.
3. Выберите совместимый с вашей версией IDE JetBrains Runtime (JBR) с поддержкой JCEF и перезапустите IDE.

Менять нужно среду запуска самой IDE. JDK проекта и настройки Gradle менять не требуется.

Если подходящего runtime нет в списке или ошибка сохраняется, обратитесь в поддержку: укажите версию IDE, ОС и строку Runtime version из окна About.
""".trimIndent()

internal fun isJcefSupported(): Boolean = try {
    JBCefApp.isSupported()
} catch (_: LinkageError) {
    false
}

/** isSupported проверяет не все несовместимости JCEF: инициализация также может дать LinkageError. */
internal suspend fun <T> withJcefRuntime(action: suspend () -> T): T = try {
    action()
} catch (error: LinkageError) {
    throw IllegalStateException(jcefRuntimeHelp, error)
}
