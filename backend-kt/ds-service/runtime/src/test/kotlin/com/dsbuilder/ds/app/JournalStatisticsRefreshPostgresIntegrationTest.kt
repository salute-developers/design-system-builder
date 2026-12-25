package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.ExposedTransactionRunner
import com.dsbuilder.ds.core.data.JournalStatisticsRefresh
import com.dsbuilder.ds.core.data.PostgresDatabasePool
import com.dsbuilder.ds.core.data.PostgresTransactionFailureMapper
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Статистика таблиц дизайн-системы пересобирается в фоне только после зафиксированной массовой записи. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalStatisticsRefreshPostgresIntegrationTest {
    @Test
    fun `committed bulk write refreshes statistics and rolled back one does not`() = runBlocking {
        IsolatedPostgresDatabase.create().use { postgres ->
            PostgresDatabasePool.create(postgres.jdbcUrl, postgres.username, postgres.password, 2, 5_000).use { pool ->
                val runner = ExposedTransactionRunner(pool.database, PostgresTransactionFailureMapper())

                runner.required<Unit> {
                    JournalStatisticsRefresh.afterCommit()
                    DsResult.Failure(DsFailure.TechnicalFailure)
                }
                runner.rollback<Unit> {
                    JournalStatisticsRefresh.afterCommit()
                    DsResult.Success(Unit)
                }
                Thread.sleep(QUIET_PERIOD_MS)
                assertEquals(0L, analyzeCount(postgres), "откаченная транзакция не запускает пересбор")

                runner.required {
                    JournalStatisticsRefresh.afterCommit()
                    JournalStatisticsRefresh.afterCommit()
                    DsResult.Success(Unit)
                }
                val deadline = System.currentTimeMillis() + WAIT_MS
                while (analyzeCount(postgres) == 0L && System.currentTimeMillis() < deadline) {
                    Thread.sleep(POLL_MS)
                }
                assertTrue(analyzeCount(postgres) > 0L, "после фиксации token_value_revisions проанализирована")
            }
        }
    }

    @Test
    fun `design system created over HTTP refreshes statistics before journal read`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            // Без пересбора статистики в тестовой обвязке: проверяется подключение фонового пересбора к созданию ДС.
            integrationTestApplication {
                application {
                    partialCatalogModule(
                        DsServiceConfiguration(
                            0, postgres.jdbcUrl, postgres.username, postgres.password, 4, 5_000,
                            null, false, false, null,
                        ),
                    )
                }
                val api = JournalHttpFixture(client)
                api.get("/api/design-systems")
                Thread.sleep(QUIET_PERIOD_MS)
                val before = analyzeCount(postgres)
                val system = api.call(
                    "POST",
                    "/api/design-systems",
                    """{"name":"Statistics","projectName":"statistics"}""",
                ).jsonObject.getValue("id").jsonPrimitive.content
                val deadline = System.currentTimeMillis() + WAIT_MS
                while (analyzeCount(postgres) == before && System.currentTimeMillis() < deadline) {
                    Thread.sleep(POLL_MS)
                }
                assertTrue(analyzeCount(postgres) > before, "создание ДС пересобрало статистику token_value_revisions")
                val summary = api.request("GET", "/api/design-systems/$system/changes/summary")
                assertEquals(HttpStatusCode.OK, summary.status)
            }
        }
    }

    private fun analyzeCount(postgres: IsolatedPostgresDatabase): Long =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT analyze_count FROM pg_stat_user_tables WHERE relname = 'token_value_revisions'",
                ).use { rows ->
                    rows.next()
                    rows.getLong(1)
                }
            }
        }

    private companion object {
        const val QUIET_PERIOD_MS = 1_500L
        const val WAIT_MS = 15_000L
        const val POLL_MS = 100L
    }
}
