package com.dsbuilder.ds.components.data

import org.jetbrains.exposed.v1.core.Key
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/**
 * Строка свойства по выбранному Core на одну транзакцию записи значения: её читают проверки `enum`, назначения Core,
 * иконки и набора состояний, и без кеша каждая шла бы в представление `properties` отдельно. Свойства в одной
 * транзакции со значениями не меняются (ручки модели и импорт меты пишут их отдельно), поэтому кеш не устаревает.
 */
internal object PropertyRows {
    private val cache = Key<MutableMap<UUID, ResultRow?>>()

    /** Строка свойства [propertyId] или null, если свойства нет в выбранном Core. */
    fun row(propertyId: UUID): ResultRow? {
        val transaction = TransactionManager.current()
        val rows = transaction.getUserData(cache) ?: mutableMapOf<UUID, ResultRow?>().also {
            transaction.putUserData(cache, it)
        }
        return rows.getOrPut(propertyId) {
            PropertiesTable.selectAll().where { PropertiesTable.id eq propertyId }.singleOrNull()
        }
    }
}
