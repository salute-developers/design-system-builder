package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.PreviewPullRequestStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Получает статус PR из публичного репозитория plasma-android. */
internal class GithubPreviewPullRequestStatus(private val token: String?) : PreviewPullRequestStatus, AutoCloseable {
    private val queue = PreviewPullRequestQueue()
    private val timeout = Duration.ofSeconds(3)
    private val client = HttpClient.newBuilder().connectTimeout(timeout).build()

    private val scope = CoroutineScope(Dispatchers.IO)

    // Каждое задание охватывает весь каталог Compose. Достаточно одного ожидающего задания.
    private val pending = Channel<suspend () -> Unit>(Channel.CONFLATED)

    init {
        scope.launch {
            for (task in pending) process(task)
        }
    }

    // Сбой одного задания не должен останавливать обработку последующих публикаций.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun process(task: suspend () -> Unit) {
        try {
            task()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            LoggerFactory.getLogger(
                GithubPreviewPullRequestStatus::class.java,
            ).warn("Preview PR cleanup failed", failure)
        }
    }

    override suspend fun check(numbers: Set<Int>, onClosed: suspend (Set<Int>) -> Unit) {
        pending.trySend { onClosed(closed(numbers)) }
    }

    override fun close() {
        pending.cancel()
        scope.cancel()
    }

    private suspend fun closed(numbers: Set<Int>): Set<Int> {
        queue.refresh(numbers)
        val confirmed = mutableSetOf<Int>()
        withTimeoutOrNull(LOOKUP_BUDGET_MILLIS) {
            repeat(numbers.size) {
                queue.checkNext { number ->
                    val closed = withTimeoutOrNull(timeout.toMillis()) {
                        runInterruptible(Dispatchers.IO) { isClosed(number) }
                    }
                    if (closed == true) confirmed.add(number)
                }
            }
        }
        return confirmed
    }

    private fun isClosed(number: Int): Boolean {
        val url = URI("https://api.github.com/repos/salute-developers/plasma-android/pulls/$number")
        val request = HttpRequest.newBuilder(url)
            .timeout(timeout)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
        token?.let { request.header("Authorization", "Bearer $it") }
        return try {
            val response = client.send(request.build(), HttpResponse.BodyHandlers.ofString())
            response.statusCode() == 200 && Json.parseToJsonElement(response.body())
                .jsonObject["state"]?.jsonPrimitive?.content == "closed"
        } catch (_: IOException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private companion object {
        const val LOOKUP_BUDGET_MILLIS = 5_000L
    }
}
