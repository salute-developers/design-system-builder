package com.dsbuilder.ds.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory

/**
 * Выполняет `ANALYZE (SKIP_LOCKED)` таблиц с `design_system_id` вне транзакций запросов. Запросы во время пересбора
 * склеиваются в один следующий проход, поэтому соединение пула занято не больше одного прохода подряд.
 */
class JournalStatisticsRefresher(private val database: Database) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val log = LoggerFactory.getLogger(JournalStatisticsRefresher::class.java)

    init {
        scope.launch {
            for (request in requests) refresh()
        }
    }

    /** Ставит пересбор в очередь, не дожидаясь его. */
    fun request() {
        requests.trySend(Unit)
    }

    override fun close() {
        requests.close()
        scope.cancel()
    }

    @Suppress("TooGenericExceptionCaught") // Сбой фонового пересбора не должен останавливать следующий проход.
    private fun refresh() {
        val started = System.nanoTime()
        try {
            transaction(db = database) {
                exec("SELECT set_config('statement_timeout', '$REFRESH_TIMEOUT', true)")
                val tables = exec(TABLES_SQL) { rows ->
                    buildList { while (rows.next()) add(rows.getString(1)) }
                }.orEmpty()
                // SKIP_LOCKED: таблицу, которую сейчас анализирует автоочистка, пропускаем, а не ждём.
                if (tables.isNotEmpty()) exec("ANALYZE (SKIP_LOCKED) ${tables.joinToString()}")
            }
            log.info("journal_statistics_refreshed durationMs={}", (System.nanoTime() - started) / NANOS_PER_MILLI)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            log.warn("journal_statistics_refresh_failed", failure)
        }
    }

    private companion object {
        const val REFRESH_TIMEOUT = "5min"
        const val NANOS_PER_MILLI = 1_000_000

        // Тот же набор таблиц, что в V56; regclass даёт имя, пригодное для подстановки в ANALYZE.
        const val TABLES_SQL = """
            SELECT c.oid::regclass::text
            FROM pg_class c
            JOIN pg_attribute a ON a.attrelid = c.oid
            WHERE c.relkind = 'r'
              AND c.relnamespace = 'public'::regnamespace
              AND a.attname = 'design_system_id'
              AND NOT a.attisdropped
            ORDER BY c.relname
        """
    }
}
