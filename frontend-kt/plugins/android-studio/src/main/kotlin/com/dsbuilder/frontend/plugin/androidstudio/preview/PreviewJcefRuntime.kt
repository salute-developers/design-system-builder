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

internal class JcefRuntimeUnavailableException(cause: Throwable) : IllegalStateException(jcefRuntimeHelp, cause)

private const val MAX_RUNTIME_CAUSES = 8
private val QUALIFIED_SYMBOL = Regex("""[A-Za-z_$][\w$]*(?:\.[A-Za-z_$][\w$]*)+""")

internal fun isJcefLinkageError(error: LinkageError): Boolean = generateSequence<Throwable>(error) { it.cause }
    .take(MAX_RUNTIME_CAUSES)
    .filterIsInstance<LinkageError>()
    .any(::hasJcefSymbol)

private fun hasJcefSymbol(error: LinkageError): Boolean {
    val symbol = error.message.orEmpty().replace('/', '.')
    // JVM method diagnostics include the return and argument types: classify the owner, not those types.
    val owner = if ('(' in symbol) {
        symbol.substringBefore('(').substringAfterLast(' ').trim('\'', '"')
    } else {
        QUALIFIED_SYMBOL.find(symbol)?.value.orEmpty()
    }
    val jcefApi = listOf("org.cef.", "com.intellij.ui.jcef.", "com.jetbrains.cef.").any { owner.startsWith(it) }
    val nativeLibrary = error is UnsatisfiedLinkError && (
        symbol.contains("no jcef in java.library.path", ignoreCase = true) ||
            listOf("libjcef", "libcef", "cef.dll").any { symbol.contains(it, ignoreCase = true) }
        )
    return jcefApi || nativeLibrary
}

internal suspend fun requireJcefSupported(supported: () -> Boolean = { JBCefApp.isSupported() }) = withJcefRuntime {
    if (!supported()) {
        throw JcefRuntimeUnavailableException(UnsupportedOperationException("JBCefApp.isSupported() is false"))
    }
}

/** isSupported проверяет не все несовместимости JCEF: инициализация также может дать LinkageError. */
internal suspend fun <T> withJcefRuntime(action: suspend () -> T): T = try {
    action()
} catch (error: LinkageError) {
    if (isJcefLinkageError(error)) throw JcefRuntimeUnavailableException(error)
    throw IllegalStateException("Не удалось создать превью: несовместимые библиотеки плагина.", error)
}
