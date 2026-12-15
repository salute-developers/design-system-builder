package com.dsbuilder.frontend.plugin.androidstudio.preview

import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefOSRHandlerFactory
import org.cef.CefBrowserSettings
import org.cef.CefClient
import org.cef.browser.CefBrowser
import org.cef.browser.CefRequestContext
import java.awt.Point
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** В новых IDE фабрика OSR перенесена в JBCefBrowserBase; обе реализации сохраняют private request context. */
internal fun previewOsrFactoryMethod(owner: Class<*> = previewOsrFactoryOwner()): Method {
    val parameters = arrayOf(
        JBCefOSRHandlerFactory::class.java,
        CefClient::class.java,
        String::class.java,
        CefRequestContext::class.java,
        CefBrowser::class.java,
        Point::class.java,
        Boolean::class.javaPrimitiveType,
        CefBrowserSettings::class.java,
    )
    return owner.declaredMethods.singleOrNull {
        it.name == "createOsrBrowser" && it.parameterTypes.contentEquals(parameters) &&
            it.returnType == CefBrowser::class.java
    } ?: throw JcefRuntimeUnavailableException(NoSuchMethodException("${owner.name}.createOsrBrowser"))
}

private fun previewOsrFactoryOwner(): Class<*> {
    val legacy = try {
        Class.forName("com.intellij.ui.jcef.CefOsrBrowserFactory", false, JBCefBrowserBase::class.java.classLoader)
    } catch (_: ClassNotFoundException) {
        null
    }
    return legacy ?: JBCefBrowserBase::class.java
}

internal fun createPreviewOsrBrowser(
    client: CefClient,
    url: String,
    context: CefRequestContext,
): CefBrowser = withOsrFactoryAccess {
    val method = previewOsrFactoryMethod()
    if (!method.trySetAccessible()) {
        throw JcefRuntimeUnavailableException(IllegalAccessException("${method.declaringClass.name}.${method.name}"))
    }
    val receiver = if (Modifier.isStatic(method.modifiers)) {
        null
    } else {
        method.declaringClass.getMethod("getInstance")
            .invoke(null)
    }
    method.invoke(
        receiver, JBCefOSRHandlerFactory.getInstance(), client, url, context, null, null, true,
        CefBrowserSettings().apply { windowless_frame_rate = 30 },
    ) as CefBrowser
}

private fun <T> withOsrFactoryAccess(action: () -> T): T = try {
    unwrapOsrInvocation(action)
} catch (error: ReflectiveOperationException) {
    throw JcefRuntimeUnavailableException(error)
} catch (error: java.lang.reflect.InaccessibleObjectException) {
    throw JcefRuntimeUnavailableException(error)
} catch (error: SecurityException) {
    throw JcefRuntimeUnavailableException(error)
}

/** Method.invoke оборачивает также LinkageError и отмену; внешний runtime guard должен видеть исходную причину. */
internal fun <T> unwrapOsrInvocation(action: () -> T): T = try {
    action()
} catch (error: InvocationTargetException) {
    throw error.targetException
}
