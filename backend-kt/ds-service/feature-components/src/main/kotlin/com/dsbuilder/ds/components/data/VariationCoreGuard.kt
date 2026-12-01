package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.domain.CoreComponentProps
import com.dsbuilder.ds.components.domain.VariationCoreProblem
import com.dsbuilder.ds.components.domain.VariationCoreRules
import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.data.TransactionCommitChecks
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.Key
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/**
 * Проверка вариаций по пропсам ядра выбранного релиза Core после любой записи имени вариации, имени или набора стилей
 * (`replaceRevision` редакций вариаций и стилей). Затронутые вариации копятся в транзакции, проверка выполняется перед
 * фиксацией ([TransactionCommitChecks]); нарушение — отказ `422` [VariationCoreRules.WRITE_CODE], транзакция
 * откатывается. Создание из сидов пишет пакетно мимо `replaceRevision` и не проверяется.
 */
internal object VariationCoreGuard {
    private val touched = Key<Touched>()

    private class Touched {
        val variations = linkedSetOf<UUID>()
        val styles = linkedSetOf<UUID>()
    }

    /** Нарушение вариации [row] из `VariationsTable`. */
    data class Problem(val row: ResultRow, val problem: VariationCoreProblem) {
        /** ID вариации. */
        val variationId: UUID get() = row[VariationsTable.id]

        /** Имя вариации. */
        val variationName: String get() = row[VariationsTable.name]

        /** ID компонента вариации. */
        val componentId: UUID get() = row[VariationsTable.componentId]
    }

    /** Отмечает запись редакции вариации [variationId]. */
    fun touchVariation(variationId: UUID) = touch { it.variations += variationId }

    /** Отмечает запись редакции стиля [styleId]. */
    fun touchStyle(styleId: UUID) = touch { it.styles += styleId }

    private fun touch(record: (Touched) -> Unit) {
        val transaction = TransactionManager.currentOrNull() ?: return
        val state = transaction.getUserData(touched) ?: Touched().also {
            transaction.putUserData(touched, it)
            TransactionCommitChecks.register(::check)
        }
        record(state)
    }

    private fun check(): DsFailure? {
        val transaction = TransactionManager.current()
        val state = transaction.getUserData(touched) ?: return null
        transaction.removeUserData(touched)
        val variationIds = state.variations + styleVariations(state.styles)
        if (variationIds.isEmpty()) return null
        val rows = VariationsTable.selectAll().where { VariationsTable.id inList variationIds }.toList()
        return problems(rows).firstOrNull()?.let { failure(it.variationName, it.problem) }
    }

    /**
     * Нарушения вариаций [rows] (`VariationsTable`) по выбранному релизу Core: пропсы ядра читаются одним запросом на
     * все компоненты, стили — только у вариаций компонентов, для которых пропсы есть.
     */
    fun problems(rows: List<ResultRow>): Sequence<Problem> {
        val props = coreProps(rows.mapTo(linkedSetOf()) { it[VariationsTable.componentId] })
        val checked = rows.filter { it[VariationsTable.componentId] in props }
        if (checked.isEmpty()) return emptySequence()
        val stylesByVariation = ComponentStylesTable.selectAll()
            .where { ComponentStylesTable.variationId inList checked.map { it[VariationsTable.id] } }
            .groupBy({ it[ComponentStylesTable.variationId] }, { it[ComponentStylesTable.name] })
        return checked.asSequence().mapNotNull { row ->
            VariationCoreRules.problem(
                props[row[VariationsTable.componentId]],
                row[VariationsTable.name],
                stylesByVariation[row[VariationsTable.id]].orEmpty(),
            )?.let { Problem(row, it) }
        }
    }

    private fun styleVariations(styleIds: Set<UUID>): Set<UUID> = if (styleIds.isEmpty()) {
        emptySet()
    } else {
        StableStylesTable.selectAll().where { StableStylesTable.id inList styleIds }
            .mapTo(linkedSetOf()) { it[StableStylesTable.variationId] }
    }

    /**
     * Пропсы корня и ключи `runtimeProps` компонентов [componentIds] по релизам Core, выбранным дизайн-системой
     * запроса, одним запросом; компонентов без пропсов в результате нет.
     */
    private fun coreProps(componentIds: Set<UUID>): Map<UUID, CoreComponentProps> {
        if (componentIds.isEmpty()) return emptyMap()
        val placeholders = componentIds.joinToString(", ") { "?" }
        return TransactionManager.current().exec(
            """
                SELECT c.component_id, c.core_props::text, ARRAY(
                    SELECT pp.name FROM core_release_properties p
                    JOIN core_release_platform_params pp ON pp.release_id = p.release_id AND pp.property_id = p.property_id
                    WHERE p.release_id = c.release_id AND p.component_id = c.component_id AND p.type = 'enum'
                )
                FROM core_release_components c JOIN core_releases r ON r.id = c.release_id
                WHERE c.component_id IN ($placeholders) AND c.core_props IS NOT NULL
                    AND c.release_id = ds_selected_core_release(r.platform)
            """.trimIndent(),
            componentIds.map { UUIDColumnType() to it },
        ) { rows ->
            buildMap {
                while (rows.next()) {
                    @Suppress("UNCHECKED_CAST")
                    val keys = (rows.getArray(3).array as Array<String>).toSet()
                    val props = CorePropRecord.decode(rows.getString(2)).associateBy { it.name }
                    put(rows.getObject(1, UUID::class.java), CoreComponentProps(props, keys))
                }
            }
        }.orEmpty()
    }

    /** Подробности нарушения для ответа записи и проблемы отчёта совместимости (ID вариации — в месте проблемы). */
    fun details(variation: String, problem: VariationCoreProblem): JsonObject = buildJsonObject {
        put("variation", variation)
        put("coreProp", problem.coreProp)
        put("kind", problem.kind)
        if (problem is VariationCoreProblem.ValuesOutside) {
            put("styles", JsonArray(problem.styles.map(::JsonPrimitive)))
            put("allowed", JsonArray(problem.allowed.map(::JsonPrimitive)))
        }
    }

    private fun failure(variation: String, problem: VariationCoreProblem) = DsFailure.Unprocessable(
        VariationCoreRules.WRITE_CODE,
        "Variation \"$variation\" conflicts with core prop \"${problem.coreProp}\"",
        details(variation, problem),
    )
}
