package com.dsbuilder.ds.core.data

import com.dsbuilder.ds.core.application.DsFailure
import org.jetbrains.exposed.v1.core.Key
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager

/**
 * Проверки, которые транзакция выполняет после успешного блока и до фиксации. Слой `data` регистрирует проверку при
 * первой записи сущности, за которой она следит (например, вариаций и стилей компонента), и копит затронутые
 * идентификаторы сам; [ExposedTransactionRunner] вызывает проверки по порядку регистрации, отказ откатывает транзакцию.
 * Так проверка не зависит от того, каким путём записи пришло изменение.
 */
object TransactionCommitChecks {
    private val checks = Key<MutableList<() -> DsFailure?>>()

    /**
     * Регистрирует проверку [check] в текущей транзакции; без транзакции ничего не делает. Пробная отмена журнала
     * может выполнить и снять проверки несколько раз за транзакцию, а [run] останавливается на первом отказе, поэтому
     * модуль, который хранит своё состояние в данных транзакции, должен сбрасывать его до или независимо от вызова
     * своей проверки и регистрировать проверку заново после её снятия.
     */
    fun register(check: () -> DsFailure?) {
        val transaction = TransactionManager.currentOrNull() ?: return
        val registered = transaction.getUserData(checks) ?: mutableListOf<() -> DsFailure?>().also {
            transaction.putUserData(checks, it)
        }
        registered += check
    }

    /** Снимает проверки текущей транзакции без выполнения: их точка сохранения уже откачена. */
    fun clear() {
        TransactionManager.currentOrNull()?.removeUserData(checks)
    }

    /**
     * Первый отказ зарегистрированных проверок текущей транзакции; проверки снимаются. Кроме фиксации транзакции,
     * вызывается пробной отменой журнала до отката её точки сохранения.
     */
    fun run(): DsFailure? {
        val transaction = TransactionManager.currentOrNull() ?: return null
        val registered = transaction.getUserData(checks) ?: return null
        transaction.removeUserData(checks)
        return registered.firstNotNullOfOrNull { it() }
    }
}
