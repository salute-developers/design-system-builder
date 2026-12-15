package com.dsbuilder.ds.app

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals

@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class HttpCreationProjectRoleTest {
    @Test
    fun `standalone worker authenticates and only accepts a refreshed role`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = mutableListOf<List<String?>>()
        server.createContext("/internal/projects/project/access-check") { exchange ->
            val headers = exchange.requestHeaders
            val names = listOf(
                "X-Refresh-Actor",
                "X-User-Id",
                "X-System-Admin",
                "X-Internal-Api-Key",
                "X-Verified-OAuth-Client",
            )
            requests += names.map(headers::getFirst)
            if (requests.size == 1) {
                val body = """{"projectRole":"OWNER"}""".toByteArray()
                exchange.responseHeaders.add("X-Actor-Refreshed", "true")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } else {
                exchange.sendResponseHeaders(403, -1)
            }
            exchange.close()
        }
        server.start()
        try {
            val roles = HttpCreationProjectRole("http://127.0.0.1:${server.address.port}", "test-internal-key")
            assertEquals("owner", roles.refreshUserRole("actor", "project", false, "builder"))
            assertEquals(null, roles.refreshUserRole("actor", "project", false, "builder"))
            assertEquals<List<List<String?>>>(
                List(2) { listOf("true", "actor", "false", "test-internal-key", "builder") },
                requests,
            )
        } finally {
            server.stop(0)
        }
    }
}
