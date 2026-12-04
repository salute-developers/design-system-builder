package com.dsbuilder.frontend.plugin.androidstudio.preview

import org.cef.browser.CefBrowser
import org.cef.browser.CefRequestContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PreviewOsrFactoryTest {
    @Test
    fun platformProvidesFactoryWithExplicitPrivateRequestContext() {
        val method = previewOsrFactoryMethod()
        assertEquals(CefRequestContext::class.java, method.parameterTypes[3])
        assertEquals(CefBrowser::class.java, method.returnType)
        assertTrue(method.trySetAccessible())
    }

    @Test
    fun missingFactoryMethodHasTypedRuntimeGuidance() {
        val error = assertFailsWith<JcefRuntimeUnavailableException> { previewOsrFactoryMethod(String::class.java) }
        assertEquals(jcefRuntimeHelp, error.message)
        assertTrue(error.cause is NoSuchMethodException)
    }
}
