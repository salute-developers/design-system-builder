package com.dsbuilder.ds.components.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PreviewPullRequestQueueTest {
    @Test
    fun `one lookup per publication reaches old PRs while newer PRs arrive`() = runBlocking {
        val queue = PreviewPullRequestQueue()
        queue.refresh(setOf(42, 41))
        queue.checkNext { assertEquals(42, it) }
        queue.refresh(setOf(43, 42, 41))
        queue.checkNext { assertEquals(41, it) }
        queue.refresh(setOf(44, 43, 42, 41))
        queue.checkNext { assertEquals(42, it) }
        queue.refresh(setOf(45, 44, 43, 42, 41))
        queue.checkNext { assertEquals(43, it) }
    }

    @Test
    fun `removed and pinned candidates leave the queue before the next lookup`() = runBlocking {
        val queue = PreviewPullRequestQueue()
        queue.refresh(setOf(42, 41))
        queue.checkNext { assertEquals(42, it) }
        queue.refresh(setOf(43, 42))
        queue.checkNext { assertEquals(42, it) }
        queue.checkNext { assertEquals(43, it) }
    }

    @Test
    fun `interrupted second lookup is first on next pass`() = runBlocking {
        val queue = PreviewPullRequestQueue()
        queue.refresh(setOf(42, 41))
        queue.checkNext { assertEquals(42, it) }
        assertFailsWith<CancellationException> {
            queue.checkNext { throw CancellationException("Batch deadline") }
        }
        queue.refresh(setOf(43, 42, 41))
        queue.checkNext { assertEquals(41, it) }
        queue.checkNext { assertEquals(42, it) }
    }
}
