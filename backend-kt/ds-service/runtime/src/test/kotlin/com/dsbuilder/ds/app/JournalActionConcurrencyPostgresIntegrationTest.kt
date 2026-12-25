package com.dsbuilder.ds.app

import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Сброс и конкурентные команды действительно ждут один барьер ДС на разных соединениях. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalActionConcurrencyPostgresIntegrationTest {
    @Test
    fun `reset serializes with both a value write and publication`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            integrationTestApplication(postgres) {
                application {
                    partialCatalogModule(
                        DsServiceConfiguration(
                            0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000,
                            null, false, false, null,
                        ),
                    )
                }
                for (operation in listOf("save", "publish")) {
                    val api = JournalHttpFixture(client, "race-$operation")
                    val fixture = api.seed(2).getValue("published").jsonObject
                    val owner = fixture.getValue("system").jsonPrimitive.content
                    val tenant = fixture.getValue("tenant").jsonPrimitive.content
                    val root = "/api/design-systems/$owner"
                    val before = api.get(root).jsonObject
                    val body = JsonObject(before.filterKeys { it in setOf("draftId", "draftRevision") })
                    val value = api.get("$root/tenants/$tenant/token-values?types=color").jsonArray
                        .first { "paletteRef" !in it.jsonObject && "sourceValue" !in it.jsonObject }
                        .jsonObject.getValue("id").jsonPrimitive.content
                    DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { barrier ->
                        barrier.autoCommit = false
                        barrier.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?,684313))").use {
                            it.setString(1, owner)
                            it.execute()
                        }
                        val (reset, concurrent) = withTimeout(30_000) {
                            coroutineScope {
                                val reset = async(Dispatchers.Default) {
                                    api.request("POST", "$root/changes/revert-draft", body.toString())
                                }
                                val other = async(Dispatchers.Default) {
                                    if (operation == "save") {
                                        api.request("PATCH", "$root/token-values/$value", """{"value":["#345678"]}""")
                                    } else {
                                        api.request(
                                            "POST",
                                            "$root/versions",
                                            JsonObject(
                                                body + ("version" to JsonPrimitive("1.0.1")),
                                            ).toString(),
                                        )
                                    }
                                }
                                try {
                                    withTimeout(10_000) {
                                        while (true) {
                                            val waiting = barrier.createStatement().use { statement ->
                                                statement.execute("SELECT pg_stat_clear_snapshot()")
                                                statement.executeQuery(
                                                    """
                                                SELECT count(*) FROM pg_stat_activity WHERE datname=current_database()
                                                  AND pid<>pg_backend_pid()
                                                  AND ((wait_event_type='Lock' AND wait_event='advisory')
                                                  OR query LIKE 'SELECT pg_try_advisory_lock(%')
                                                    """.trimIndent(),
                                                ).use {
                                                    it.next()
                                                    it.getInt(1)
                                                }
                                            }
                                            if (waiting >= 2) break
                                            delay(10)
                                        }
                                    }
                                    barrier.createStatement().use { statement ->
                                        statement.executeQuery(
                                            """
                                            SELECT COALESCE(max(EXTRACT(EPOCH FROM (clock_timestamp()-waitstart))*1000),0)
                                            FROM pg_locks WHERE locktype='advisory' AND NOT granted
                                              AND database=(SELECT oid FROM pg_database WHERE datname=current_database())
                                            """.trimIndent(),
                                        ).use { rows ->
                                            check(rows.next())
                                            val waitMillis = rows.getDouble(1)
                                            assertTrue(waitMillis > 0)
                                            journalReport("dsb-journal-concurrency-metrics.txt")
                                                .appendText("race-$operation-lock-wait: $waitMillis ms\n")
                                        }
                                    }
                                } finally {
                                    barrier.commit()
                                }
                                reset.await() to other.await()
                            }
                        }
                        val resetAccepted = reset.status in setOf(HttpStatusCode.OK, HttpStatusCode.Conflict)
                        assertTrue(resetAccepted, reset.bodyAsText())
                        if (operation == "save") {
                            assertEquals(HttpStatusCode.OK, concurrent.status, concurrent.bodyAsText())
                            val page = api.get("$root/changes/actions").jsonObject
                            assertTrue(page.getValue("items").jsonArray.isNotEmpty())
                        } else {
                            assertTrue(
                                concurrent.status in setOf(HttpStatusCode.Created, HttpStatusCode.Conflict),
                                concurrent.bodyAsText(),
                            )
                            val resetWon = reset.status == HttpStatusCode.OK
                            val publicationWon = concurrent.status == HttpStatusCode.Created
                            assertTrue(resetWon != publicationWon)
                            val page = api.get("$root/changes/actions").jsonObject
                            assertTrue(page.getValue("items").jsonArray.isEmpty())
                        }
                    }
                }
            }
        }
    }
}
