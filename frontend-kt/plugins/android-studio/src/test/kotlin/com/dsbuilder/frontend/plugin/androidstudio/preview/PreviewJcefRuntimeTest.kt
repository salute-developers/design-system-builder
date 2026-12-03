package com.dsbuilder.frontend.plugin.androidstudio.preview

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        val cause = NoSuchMethodError("JCefAppConfig.isRemoteEnabled")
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
        val cause = NoSuchMethodError("JCefAppConfig.isRemoteEnabled")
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
}
