package com.dsbuilder.ds.app

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class DsServiceConfigurationTest {
    @Test
    fun `blank publication sync gateway is optional`() {
        val configuration = DsServiceConfiguration.fromEnvironment(mapOf("DS_PUBLISH_SYNC_GATEWAY" to " "))
        assertNull(configuration.publishSyncGatewayUri)
    }

    @Test
    fun `accepts an HTTPS publication sync gateway with a path prefix`() {
        val address = "https://sync.example.test:8443/internal/"
        val configuration = DsServiceConfiguration.fromEnvironment(mapOf("DS_PUBLISH_SYNC_GATEWAY" to address))
        assertEquals(URI.create(address), configuration.publishSyncGatewayUri)
    }

    @Test
    fun `invalid publication sync gateway fails configuration without disclosing its value`() {
        val invalidAddresses = listOf(
            "http://sync.example.test",
            "https://",
            "https://sync.example.test:70000",
            "https://user:password@sync.example.test",
            "https://sync.example.test?token=example",
            "https://sync.example.test#fragment",
        )
        invalidAddresses.forEach { address ->
            val failure = assertFailsWith<IllegalArgumentException> {
                DsServiceConfiguration.fromEnvironment(mapOf("DS_PUBLISH_SYNC_GATEWAY" to address))
            }
            val message = requireNotNull(failure.message)
            assertContains(message, "DS_PUBLISH_SYNC_GATEWAY")
            assertFalse(address in message)
        }
    }
}
