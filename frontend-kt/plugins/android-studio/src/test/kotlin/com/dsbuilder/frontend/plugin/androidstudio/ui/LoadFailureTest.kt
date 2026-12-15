package com.dsbuilder.frontend.plugin.androidstudio.ui

import com.dsbuilder.frontend.plugin.androidstudio.preview.JcefRuntimeUnavailableException
import com.dsbuilder.frontend.plugin.androidstudio.preview.jcefRuntimeHelp
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LoadFailureTest {
    @Test
    fun runtimeFailureCarriesWarningKind() = runBlocking {
        val result = runCatchingLoad<Unit> { throw JcefRuntimeUnavailableException(NoSuchMethodException("OSR")) }
        val failure = assertIs<LoadState.Failed>(result)
        assertEquals(LoadFailureKind.JCEF_RUNTIME, failure.kind)
        assertEquals(jcefRuntimeHelp, failure.message)
    }

    @Test
    fun messageTextDoesNotDetermineFailureKind() = runBlocking {
        val result = runCatchingLoad<Unit> { error(jcefRuntimeHelp) }
        assertEquals(LoadFailureKind.GENERAL, assertIs<LoadState.Failed>(result).kind)
    }
}
