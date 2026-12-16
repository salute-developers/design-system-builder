package com.dsbuilder.ds.components.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertFalse

class GithubPreviewPullRequestStatusTest {
    @Test
    fun `worker keeps only the last pending check and survives a cleanup failure`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val skipped = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        GithubPreviewPullRequestStatus(null).use { status ->
            withTimeout(5_000) {
                // Пустой набор исключает сетевой вызов. Управляем только завершением очистки.
                status.check(emptySet()) {
                    started.complete(Unit)
                    resume.await()
                    error("Simulated cleanup failure")
                }
                started.await()
                status.check(emptySet()) { skipped.complete(Unit) }
                status.check(emptySet()) { finished.complete(Unit) }
                resume.complete(Unit)
                finished.await()
                assertFalse(skipped.isCompleted)
            }
        }
    }
}
