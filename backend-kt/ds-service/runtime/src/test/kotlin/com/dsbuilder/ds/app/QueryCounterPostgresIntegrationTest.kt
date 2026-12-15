package com.dsbuilder.ds.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.MDC
import kotlin.test.Test
import kotlin.test.assertEquals

/** SQL другого запроса и фонового worker не должен попадать в измерение HTTP-вызова. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class QueryCounterPostgresIntegrationTest {
    @Test
    fun `request counter excludes concurrent background SQL and other correlation IDs`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            val database = Database.connect(postgres.jdbcUrl, user = postgres.username, password = postgres.password)
            try {
                val (value, count) = runBlocking {
                    QueryCounter.countRequest { id ->
                        coroutineScope {
                            val request = async(Dispatchers.IO) { queries(database, id, 2) }
                            val background = async(Dispatchers.IO) { queries(database, null, 3) }
                            val other = async(Dispatchers.IO) { queries(database, "other-request", 4) }
                            request.await()
                            background.await()
                            other.await()
                            "response"
                        }
                    }
                }
                assertEquals("response", value)
                assertEquals(2L, count)
            } finally {
                TransactionManager.closeAndUnregister(database)
            }
        }
    }

    private fun queries(database: Database, correlationId: String?, count: Int) {
        val previous = MDC.getCopyOfContextMap()
        try {
            MDC.clear()
            correlationId?.let { MDC.put("correlationId", it) }
            transaction(database) { repeat(count) { exec("SELECT 1") } }
        } finally {
            if (previous == null) MDC.clear() else MDC.setContextMap(previous)
        }
    }
}
