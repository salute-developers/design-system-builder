package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.data.ExposedTransactionRunner
import com.dsbuilder.ds.core.data.PostgresDatabasePool
import com.dsbuilder.ds.core.data.PostgresTransactionFailureMapper
import com.dsbuilder.ds.core.data.withJournalReadTimeout
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.data.ExposedDraftChangeRepository
import com.dsbuilder.ds.designsystems.data.designSystemDraftChangeHandler
import com.dsbuilder.ds.designsystems.domain.DesignSystemId
import com.dsbuilder.ds.themes.data.ThemeJournalCandidateProjection
import com.dsbuilder.ds.themes.data.themeDraftChangeHandlers
import com.dsbuilder.ds.themes.data.themeDraftChangePolicy
import com.dsbuilder.ds.tokens.data.tokenDraftChangeHandlers
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Чтение журнала ограничено по времени, лимит не переживает чтение, а отказы не повторяются скрыто. */
@org.junit.experimental.categories.Category(com.dsbuilder.testing.IntegrationTest::class)
class JournalReadTimeoutPostgresIntegrationTest {
    @Test
    fun `cancelled journal statement runs once and the limit never outlives the read`() = runBlocking {
        IsolatedPostgresDatabase.create().use { postgres ->
            pool(postgres).use { pool ->
                val runner = ExposedTransactionRunner(pool.database, PostgresTransactionFailureMapper())
                val original = assertIs<DsResult.Success<String>>(runner.readOnly { DsResult.Success(timeout()) })
                    .value

                var attempts = 0
                val cancelled = runner.readOnly<Unit> {
                    attempts++
                    withJournalReadTimeout("200ms") { exec("SELECT pg_sleep(2)") }
                    DsResult.Success(Unit)
                }
                assertEquals(DsFailure.TechnicalFailure, assertIs<DsResult.Failure>(cancelled).error)
                assertEquals(1, attempts, "отменённое чтение не повторяется")

                val restored = runner.required {
                    val inside = withJournalReadTimeout("5s") { timeout() }
                    DsResult.Success(inside to timeout())
                }
                assertEquals("5s" to original, assertIs<DsResult.Success<Pair<String, String>>>(restored).value)

                // В пуле одно соединение: следующая транзакция идёт по тому же физическому сеансу.
                assertEquals(
                    original,
                    assertIs<DsResult.Success<String>>(runner.readOnly { DsResult.Success(timeout()) }).value,
                )
            }
        }
    }

    @Test
    fun `serialization conflicts keep their own retries without exposed multiplying them`() = runBlocking {
        IsolatedPostgresDatabase.create().use { postgres ->
            pool(postgres).use { pool ->
                val runner = ExposedTransactionRunner(pool.database, PostgresTransactionFailureMapper())
                var conflicts = 0
                val conflict = runner.required<Unit> {
                    conflicts++
                    throw SQLException("conflict", "40001")
                }
                assertIs<DsResult.Failure>(conflict)
                assertEquals(3, conflicts, "только собственные попытки ExposedTransactionRunner")

                var duplicates = 0
                val duplicate = runner.required<Unit> {
                    duplicates++
                    throw SQLException("duplicate", "23505")
                }
                assertIs<DsResult.Failure>(duplicate)
                assertEquals(3, duplicates, "гонка одновременной вставки повторяется так же, как 40001")

                var violations = 0
                val violation = runner.required<Unit> {
                    violations++
                    throw SQLException("violation", "23503")
                }
                assertIs<DsResult.Failure>(violation)
                assertEquals(1, violations, "прочие ошибки SQL не повторяются")

                var duplicateReads = 0
                val duplicateRead = runner.readOnly<Unit> {
                    duplicateReads++
                    throw SQLException("duplicate", "23505")
                }
                assertIs<DsResult.Failure>(duplicateRead)
                assertEquals(1, duplicateReads, "чтение не повторяется")
            }
        }
    }

    @Test
    fun `locked journal summary is cancelled by the limit and later reads succeed`() {
        IsolatedPostgresDatabase.create().use { postgres ->
            pool(postgres).use { pool ->
                val fixture = transaction(db = pool.database) {
                    JournalProjectionSqlFixture(4).also { it.value("[0]", "[1]") }
                }
                val owner = DesignSystemId(fixture.owner)
                val project = ProjectId("project")
                val handlers = listOf(designSystemDraftChangeHandler()) +
                    themeDraftChangeHandlers() + tokenDraftChangeHandlers()
                fun repository(timeout: String) = ExposedDraftChangeRepository(
                    handlers,
                    listOf(themeDraftChangePolicy()),
                    journalProjections = listOf(ThemeJournalCandidateProjection()),
                    journalReadTimeout = timeout,
                )

                DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use { lock ->
                    lock.autoCommit = false
                    lock.createStatement().use {
                        it.execute("LOCK TABLE token_value_revisions IN ACCESS EXCLUSIVE MODE")
                    }
                    val started = System.nanoTime()
                    val failure = runCatching {
                        transaction(db = pool.database) {
                            runBlocking { repository("300ms").actionSummary(project, false, owner, null) }
                        }
                    }.exceptionOrNull()
                    val elapsedMs = (System.nanoTime() - started) / 1_000_000
                    val cause = generateSequence(failure) { it.cause }.filterIsInstance<SQLException>().first()
                    assertEquals("57014", cause.sqlState)
                    assertTrue(elapsedMs < 3_000, "чтение отменено по лимиту, а не по снятию блокировки: $elapsedMs мс")
                    lock.rollback()
                }

                transaction(db = pool.database) {
                    val before = timeout()
                    assertNotNull(
                        runBlocking { repository("300ms").actionSummary(project, false, owner, null) },
                    )
                    // Откат раздела и публикация читают журнал внутри своей транзакции: после чтения лимита нет.
                    runBlocking { repository("300ms").actions(project, false, owner, null) }
                    assertEquals(before, timeout())
                }
            }
        }
    }

    private fun pool(postgres: IsolatedPostgresDatabase) =
        PostgresDatabasePool.create(postgres.jdbcUrl, postgres.username, postgres.password, 1, 5_000)

    private fun timeout(): String = requireNotNull(
        TransactionManager.current().exec("SELECT current_setting('statement_timeout')") { rows ->
            if (rows.next()) rows.getString(1) else null
        },
    )

    private fun exec(sql: String) {
        TransactionManager.current().exec(sql)
    }
}
