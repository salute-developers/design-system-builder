package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import com.dsbuilder.ds.core.application.DsFailure
import org.jetbrains.exposed.v1.core.IntegerColumnType
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/** Фиксирует вид и порядок связи стартового пакета для этой ДС. */
internal fun saveWebSeedDependency(system: UUID, parent: UUID, child: UUID, type: String, order: Int?) {
    TransactionManager.current().exec(
        """WITH dependency AS (
            INSERT INTO component_deps (parent_id, child_id, type, "order") VALUES (?, ?, ?::relation_type, ?)
            ON CONFLICT (parent_id, child_id) DO UPDATE SET parent_id = EXCLUDED.parent_id
            RETURNING id
        )
        INSERT INTO design_system_seed_dependencies (design_system_id, dependency_id, type, "order")
        SELECT ?, id, ?::relation_type, ? FROM dependency""",
        listOf(
            UUIDColumnType() to parent,
            UUIDColumnType() to child,
            TextColumnType() to type,
            IntegerColumnType() to order,
            UUIDColumnType() to system,
            TextColumnType() to type,
            IntegerColumnType() to order,
        ),
    )
}

/** Проверяет ссылку в самом стартовом пакете до обращения к каталогу Core. */
internal fun validateWebSeedDependency(names: Set<String>, parent: String, child: String, type: String) {
    val reason = when {
        parent !in names -> "отсутствует компонент $parent"
        child !in names -> "отсутствует компонент $child"
        RelationTypeDb.fromWire(type) == null -> "неизвестный тип $type"
        else -> return
    }
    invalidWebPackage("Неверная связь $parent → $child: $reason")
}

internal fun invalidWebPackage(reason: String): Nothing =
    throw DesignSystemInitializationException(
        DsFailure.Unprocessable(
            "WEB_SEED_INVALID",
            "Ошибка стартового пакета Web. $reason. Передайте сообщение администратору.",
            mapOf("seed" to "component-seeds.json"),
        ),
    )
