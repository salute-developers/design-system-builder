package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.PreviewPullRequestStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/** Получает статус PR из публичного репозитория plasma-android. */
internal class GithubPreviewPullRequestStatus(private val token: String?) : PreviewPullRequestStatus {
    private val firstRequest = AtomicInteger()
    private val timeout = Duration.ofSeconds(3)
    private val client = HttpClient.newBuilder().connectTimeout(timeout).build()

    override suspend fun closed(numbers: Set<Int>): Set<Int> {
        if (numbers.isEmpty()) return emptySet()
        val ordered = numbers.toList()
        val start = Math.floorMod(firstRequest.getAndIncrement(), ordered.size)
        val confirmed = mutableSetOf<Int>()
        withTimeoutOrNull(LOOKUP_BUDGET_MILLIS) {
            for (offset in ordered.indices) {
                val number = ordered[(start + offset) % ordered.size]
                if (runInterruptible(Dispatchers.IO) { isClosed(number) }) confirmed.add(number)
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
