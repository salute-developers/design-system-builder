package com.dsbuilder.ds.core.data

import org.jetbrains.exposed.v1.core.Key
import org.jetbrains.exposed.v1.core.Transaction
import org.jetbrains.exposed.v1.core.statements.StatementInterceptor
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.concurrent.ConcurrentHashMap

/**
 * Пересбор статистики планировщика после массовой записи строк одной дизайн-системы.
 *
 * Создание, импорт ДС и создание темы добавляют тысячи строк в таблицы с `design_system_id`. До автоанализа
 * (V56, обход раз в минуту) планировщик оценивает выборку новой ДС в одну строку, и чтения журнала упираются
 * в лимит. Слой `data` вызывает [afterCommit] в транзакции такой записи; после её фиксации пул запускает
 * [JournalStatisticsRefresher]. Откаченная транзакция (пробный прогон, отказ, повтор) пересбор не запускает.
 */
object JournalStatisticsRefresh {
    private val requested = Key<Boolean>()
    private val refreshers = ConcurrentHashMap<Database, JournalStatisticsRefresher>()

    /** Просит пересобрать статистику после фиксации текущей транзакции; без транзакции или пула ничего не делает. */
    fun afterCommit() {
        val transaction = TransactionManager.currentOrNull() ?: return
        val refresher = refreshers[transaction.db] ?: return
        if (transaction.getUserData(requested) == true) return
        transaction.putUserData(requested, true)
        transaction.registerInterceptor(AfterCommit(refresher))
    }

    internal fun register(database: Database, refresher: JournalStatisticsRefresher) {
        refreshers[database] = refresher
    }

    internal fun unregister(database: Database) {
        refreshers.remove(database)
    }

    private class AfterCommit(private val refresher: JournalStatisticsRefresher) : StatementInterceptor {
        // Exposed фиксирует транзакцию и после явного rollback(): такая фиксация пуста.
        @Volatile
        private var rolledBack = false

        override fun beforeRollback(transaction: Transaction) {
            rolledBack = true
        }

        override fun afterCommit(transaction: Transaction) {
            if (!rolledBack) refresher.request()
        }
    }
}
