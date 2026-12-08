package com.dsbuilder.ds.components.data

import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.Connection
import java.sql.SQLException

private const val KEY = "hashtextextended('ds-builder:compose-create', 0)"

/** Сеансовая блокировка защищает раскладку до проверки прав. Соединение принадлежит текущей транзакции. */
internal suspend fun <T : Any> withSeedCreationSlot(wait: Boolean, block: suspend () -> T): T? {
    val connection = TransactionManager.current().connection.connection as Connection
    val acquire = if (wait) "SELECT pg_advisory_lock($KEY), true" else "SELECT pg_try_advisory_lock($KEY)"
    if (!connection.lockQuery(acquire, if (wait) 2 else 1)) return null
    try {
        return block()
    } catch (failure: SQLException) {
        // Ошибка SQL откатывает всю попытку. Разблокировка возможна и после отката транзакции.
        connection.rollback()
        throw failure
    } finally {
        check(connection.lockQuery("SELECT pg_advisory_unlock($KEY)", 1))
    }
}

/** При неизвестном результате блокировки сеанс нельзя возвращать в пул. */
private fun Connection.lockQuery(sql: String, column: Int): Boolean = try {
    createStatement().use { statement ->
        statement.executeQuery(sql).use { rows -> rows.next() && rows.getBoolean(column) }
    }
} catch (failure: SQLException) {
    abort(Runnable::run)
    throw failure
}
