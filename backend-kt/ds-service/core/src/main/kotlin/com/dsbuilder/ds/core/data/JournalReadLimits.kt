package com.dsbuilder.ds.core.data

import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.SQLException

/**
 * Лимит времени каждого отдельного SQL-запроса чтения журнала по умолчанию в формате `statement_timeout` PostgreSQL.
 * Чтение из нескольких запросов в целом может идти дольше.
 */
const val JOURNAL_READ_STATEMENT_TIMEOUT: String = "15s"

/**
 * Выполняет [block] в текущей транзакции с ограничением времени каждого SQL-запроса [timeout] и после него
 * возвращает прежнее значение `statement_timeout`.
 *
 * Значение задаётся локально для транзакции, поэтому соединение вернётся в пул с исходной настройкой даже при
 * сбое. Восстановление нужно для вызовов изнутри отката и публикации: их запросы после чтения журнала идут без
 * лимита. Если запрос отменён и транзакция уже в состоянии ошибки, восстановление пропускается: транзакция
 * откатится вместе со значением, а исходная ошибка не подменяется.
 */
@Suppress("TooGenericExceptionCaught") // Любой сбой блока лишь помечается и пробрасывается дальше.
inline fun <T> withJournalReadTimeout(timeout: String = JOURNAL_READ_STATEMENT_TIMEOUT, block: () -> T): T {
    val previous = setJournalStatementTimeout(timeout)
    // Ранний non-local return из блока — не сбой: восстановление идёт обычным путём.
    var failed = false
    try {
        return block()
    } catch (failure: Throwable) {
        failed = true
        throw failure
    } finally {
        restoreJournalStatementTimeout(previous, failed)
    }
}

/** Ставит `statement_timeout` текущей транзакции и возвращает прежнее значение. */
@PublishedApi
internal fun setJournalStatementTimeout(value: String): String {
    val transaction = TransactionManager.current()
    val previous = transaction.exec("SELECT current_setting('statement_timeout')") { rows ->
        if (rows.next()) rows.getString(1) else null
    }
    transaction.exec(
        "SELECT set_config('statement_timeout', ?, true)",
        listOf(TextColumnType() to value),
    )
    return requireNotNull(previous) { "statement_timeout is not readable" }
}

/**
 * Возвращает прежний `statement_timeout`. После сбоя блока ошибка восстановления не подменяет исходную:
 * прерванная транзакция откатится вместе со значением.
 */
@PublishedApi
@Suppress("SwallowedException")
internal fun restoreJournalStatementTimeout(previous: String, afterFailure: Boolean) {
    if (!afterFailure) {
        setJournalStatementTimeout(previous)
        return
    }
    try {
        setJournalStatementTimeout(previous)
    } catch (_: SQLException) {
        // ExposedSQLException наследует SQLException; транзакция уже в состоянии ошибки.
    }
}
