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
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Статистика таблиц дизайн-системы пересобирается в фоне только после зафиксированной массовой записи. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalStatisticsRefreshPostgresIntegrationTest {
    @Test
    fun `committed bulk write refreshes statistics of large tables only and rolled back one does not`() = runBlocking {
        IsolatedPostgresDatabase.create().use { postgres ->
            PostgresDatabasePool.create(postgres.jdbcUrl, postgres.username, postgres.password, 2, 5_000).use { pool ->
                val runner = ExposedTransactionRunner(pool.database, PostgresTransactionFailureMapper())
                runner.required {
                    // Без внешних ключей и триггеров: таблице нужен только объём больше порога пересбора.
                    // afterCommit() не вызывается, поэтому эта запись пересбор не запускает.
                    TransactionManager.current().exec("SET LOCAL session_replication_role = replica")
                    TransactionManager.current().exec(
                        "INSERT INTO $LARGE_TABLE (design_system_id) " +
                            "SELECT gen_random_uuid() FROM generate_series(1, $LARGE_ROWS)",
                    )
                    DsResult.Success(Unit)
                }

                runner.required<Unit> {
                    JournalStatisticsRefresh.afterCommit()
                    DsResult.Failure(DsFailure.TechnicalFailure)
                }
                runner.rollback<Unit> {
                    JournalStatisticsRefresh.afterCommit()
                    DsResult.Success(Unit)
                }
                Thread.sleep(QUIET_PERIOD_MS)
                assertEquals(0L, analyzeCount(postgres, LARGE_TABLE), "откаченная транзакция не запускает пересбор")

                runner.required {
                    JournalStatisticsRefresh.afterCommit()
                    JournalStatisticsRefresh.afterCommit()
                    DsResult.Success(Unit)
                }
                awaitAnalyzed(postgres, LARGE_TABLE, 0L)
                awaitRefreshIdle(postgres)
                assertTrue(analyzeCount(postgres, LARGE_TABLE) > 0L, "после фиксации большая таблица проанализирована")
                assertEquals(
                    0L,
                    analyzeCount(postgres, THEME_TABLE),
                    "почти пустая таблица не анализируется: её статистика испортила бы планы растущей таблицы",
                )
            }
        }
    }

    @Test
    fun `design system and theme created over HTTP refresh statistics before journal read`() {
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
                val system = api.call(
                    "POST",
                    "/api/design-systems",
                    """{"name":"Statistics","projectName":"statistics"}""",
                ).jsonObject.getValue("id").jsonPrimitive.content
                // Проход после создания ДС завершается до темы и не застаёт её незафиксированные строки.
                Thread.sleep(QUIET_PERIOD_MS)
                awaitRefreshIdle(postgres)
                val before = analyzeCount(postgres, THEME_TABLE)
                // Тема заполняет token_value_revisions тысячами строк, и таблица переходит порог пересбора.
                api.call("POST", "/api/design-systems/$system/tenants", """{"name":"Statistics theme"}""")
                awaitAnalyzed(postgres, THEME_TABLE, before)
                assertTrue(
                    analyzeCount(postgres, THEME_TABLE) > before,
                    "создание темы пересобрало статистику значений",
                )
                val summary = api.request("GET", "/api/design-systems/$system/changes/summary")
                assertEquals(HttpStatusCode.OK, summary.status)
            }
        }
    }

    private fun awaitAnalyzed(postgres: IsolatedPostgresDatabase, table: String, before: Long) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (analyzeCount(postgres, table) == before && System.currentTimeMillis() < deadline) {
            Thread.sleep(POLL_MS)
        }
    }

    /** Счётчик обновляется после каждой таблицы прохода, поэтому выводы делаются только после его конца. */
    private fun awaitRefreshIdle(postgres: IsolatedPostgresDatabase) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (
            query(
                postgres,
                "SELECT count(*) FROM pg_stat_activity WHERE state = 'active' AND query LIKE 'ANALYZE (SKIP_LOCKED)%'",
            ) > 0L && System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(POLL_MS)
        }
    }

    private fun analyzeCount(postgres: IsolatedPostgresDatabase, table: String): Long =
        query(postgres, "SELECT analyze_count FROM pg_stat_user_tables WHERE relname = '$table'")

    private fun query(postgres: IsolatedPostgresDatabase, sql: String): Long =
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    sql,
                ).use { rows ->
                    rows.next()
                    rows.getLong(1)
                }
            }
        }

    private companion object {
        const val LARGE_TABLE = "design_system_documents"
        const val LARGE_ROWS = 20_000
        const val THEME_TABLE = "token_value_revisions"
        const val QUIET_PERIOD_MS = 1_500L
        const val WAIT_MS = 15_000L
        const val POLL_MS = 100L
    }
}
