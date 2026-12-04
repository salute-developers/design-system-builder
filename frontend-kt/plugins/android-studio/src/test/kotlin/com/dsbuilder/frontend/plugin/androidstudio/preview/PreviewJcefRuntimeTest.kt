package com.dsbuilder.frontend.plugin.androidstudio.preview

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame

class PreviewJcefRuntimeTest {
    private class BrokenFactory(private val failure: Throwable) {
        fun create() { throw failure }
    }

    private suspend fun callFactory(failure: Throwable): Any? = withJcefRuntime {
        unwrapOsrInvocation {
            BrokenFactory::class.java.getDeclaredMethod("create").apply { trySetAccessible() }
                .invoke(BrokenFactory(failure))
        }
    }

    @Test
    fun reflectedFactoryLinkageErrorIncludesTheRuntimeGuidance() = runBlocking {
        val cause = NoSuchMethodError("com.jetbrains.cef.JCefAppConfig.isRemoteEnabled")
        val error = assertFailsWith<IllegalStateException> { callFactory(cause) }
        assertSame(cause, error.cause)
        assertEquals(jcefRuntimeHelp, error.message)
    }

    @Test
    fun reflectedFactoryCancellationIsNotConvertedToRuntimeError() = runBlocking {
        val cancellation = CancellationException("closed")
        assertSame(cancellation, assertFailsWith<CancellationException> { callFactory(cancellation) })
    }

    @Test
    fun incompatibleJcefApiBecomesRecoverableErrorWithOriginalCause() = runBlocking {
        val cause = NoSuchMethodError("com.jetbrains.cef.JCefAppConfig.isRemoteEnabled")
        val error = assertFailsWith<IllegalStateException> { withJcefRuntime<Unit> { throw cause } }
        assertSame(cause, error.cause)
        assertEquals(jcefRuntimeHelp, error.message)
    }

    @Test
    fun cancellationIsNotConvertedToRuntimeError() = runBlocking {
        val cancellation = CancellationException("closed")
        val error = assertFailsWith<CancellationException> { withJcefRuntime<Unit> { throw cancellation } }
        assertSame(cancellation, error)
    }

    @Test
    fun compatibleRuntimeReturnsResult() = runBlocking {
        assertEquals("ready", withJcefRuntime { "ready" })
    }

    @Test
    fun unrelatedLinkageDoesNotRecommendChangingRuntime() = runBlocking {
        listOf(
            NoSuchMethodError("com.sdds.compose.uikit.TextField"),
            NoSuchMethodError("'void com.sdds.Example.use(org.cef.CefApp)'"),
            UnsatisfiedLinkError("'void com.sdds.Example.use(com.intellij.ui.jcef.JBCefApp)'"),
        ).forEach { cause ->
            val error = assertFailsWith<IllegalStateException> { withJcefRuntime<Unit> { throw cause } }
            assertSame(cause, error.cause)
            assertFalse(error is JcefRuntimeUnavailableException)
            assertFalse(error.message.orEmpty().contains("Choose Boot Java Runtime"))
        }
    }

    @Test
    fun missingJcefClassAndNativeLibraryHaveRuntimeGuidance() = runBlocking {
        listOf(
            NoSuchMethodError("'java.lang.String org.cef.CefApp.getVersion()'"),
            NoClassDefFoundError("org/cef/CefApp"),
            UnsatisfiedLinkError("no jcef in java.library.path"),
            ExceptionInInitializerError(UnsatisfiedLinkError("no jcef in java.library.path")),
        )
            .forEach { cause ->
                val error = assertFailsWith<JcefRuntimeUnavailableException> {
                    withJcefRuntime<Unit> { throw cause }
                }
                assertSame(cause, error.cause)
            }
    }

    @Test
    fun unsupportedRuntimeBecomesTypedFailure() = runBlocking<Unit> {
        assertFailsWith<JcefRuntimeUnavailableException> { requireJcefSupported { false } }
    }

    @Test
    fun unrelatedSupportCheckLinkageDoesNotRecommendRuntime() = runBlocking {
        val cause = NoSuchMethodError("com.sdds.compose.uikit.TextField")
        val error = assertFailsWith<IllegalStateException> { requireJcefSupported { throw cause } }
        assertSame(cause, error.cause)
        assertFalse(error is JcefRuntimeUnavailableException)
    }
}
