package com.dsbuilder.projects.feature.projects.data.keycloak

import com.dsbuilder.projects.feature.projects.application.IdentityProviderUnavailableException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.url
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class KeycloakIdentityLookupFailureTest {
    private val configuration = KeycloakIdentityLookupConfiguration(
        "http://keycloak.test",
        "dsbuilder",
        "projects-service",
        "private-secret",
        1500.milliseconds,
    )

    @Test
    fun `timeout keeps its cause and reports safe diagnostic fields`() = runBlocking {
        val timeout = HttpRequestTimeoutException(HttpRequestBuilder().apply { url("http://secret.invalid/private") })
        val diagnostics = mutableListOf<String>()
        HttpClient(MockEngine { throw timeout }).use { client ->
            val lookup = KeycloakIdentityUserLookup(configuration, client, diagnostics::add)
            val failure = assertFailsWith<IdentityProviderUnavailableException> {
                lookup.findRegisteredUserByEmail("private-user@example.com")
            }
            assertTrue(generateSequence(failure.cause) { it.cause }.any { it is HttpRequestTimeoutException })
        }
        val diagnostic = diagnostics.single()
        assertTrue(diagnostic.contains("operation=user-by-email category=timeout"))
        assertTrue(diagnostic.contains("durationMs="))
        listOf("private-secret", "private-user", "secret.invalid", "Authorization").forEach {
            assertFalse(diagnostic.contains(it))
        }
    }

    @Test
    fun `http failure retains safe status without logging response body`() = runBlocking {
        val diagnostics = mutableListOf<String>()
        HttpClient(MockEngine { respond("private-response", HttpStatusCode.Unauthorized) }).use { client ->
            val lookup = KeycloakIdentityUserLookup(configuration, client, diagnostics::add)
            val failure = assertFailsWith<IdentityProviderUnavailableException> {
                lookup.activeAdmin("private-user", false, null)
            }
            assertNotNull(failure.cause)
            assertTrue(failure.cause!!.message.orEmpty().contains("401"))
        }
        assertTrue(diagnostics.single().contains("category=http status=401"))
        assertFalse(diagnostics.single().contains("private-response"))
        assertFalse(diagnostics.single().contains("private-user"))
    }

    @Test
    fun `cancellation is propagated without dependency failure diagnostic`() = runBlocking {
        val cancelled = CancellationException("cancelled")
        val diagnostics = mutableListOf<String>()
        HttpClient(MockEngine { throw cancelled }).use { client ->
            val lookup = KeycloakIdentityUserLookup(configuration, client, diagnostics::add)
            assertFailsWith<CancellationException> { lookup.activeAdmin("actor", false, null) }
        }
        assertTrue(diagnostics.isEmpty())
    }

    @Test
    fun `already classified failure is not wrapped again`() = runBlocking {
        val original = IdentityProviderUnavailableException()
        val diagnostics = mutableListOf<String>()
        HttpClient(MockEngine { throw original }).use { client ->
            val lookup = KeycloakIdentityUserLookup(configuration, client, diagnostics::add)
            val failure = assertFailsWith<IdentityProviderUnavailableException> {
                lookup.activeAdmin("actor", false, null)
            }
            assertEquals(original.message, failure.message)
        }
        assertEquals(emptyList(), diagnostics)
    }
}
