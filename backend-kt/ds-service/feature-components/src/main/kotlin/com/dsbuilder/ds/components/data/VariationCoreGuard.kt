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
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Key
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.UUIDColumnType
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.util.UUID

/**
 * Проверка вариаций по пропсам ядра выбранного релиза Core после любой записи имени вариации, имени или набора стилей
 * (`replaceRevision` редакций вариаций и стилей, а также вариаций и значений вариаций оформления: имена оформления
 * экспортируются в пакет). Затронутые вариации копятся в транзакции, проверка выполняется перед фиксацией
 * ([TransactionCommitChecks]); нарушение — отказ `422` [VariationCoreRules.WRITE_CODE], транзакция откатывается.
 * Создание из сидов пишет пакетно мимо `replaceRevision` и не проверяется.
 */
internal object VariationCoreGuard {
    private val touched = Key<Touched>()

    private class Touched {
        val variations = linkedSetOf<UUID>()
        val styles = linkedSetOf<UUID>()
        val appearanceVariations = linkedSetOf<UUID>()
        val appearanceVariationValues = linkedSetOf<UUID>()
    }

    /**
     * Нарушение вариации [variationId]: по каталожным именам ([appearanceId] = null) или по именам, которые
     * экспортирует оформление [appearanceId].
     */
    data class Problem(
        /** ID вариации. */
        val variationId: UUID,
        /** ID компонента вариации. */
        val componentId: UUID,
        /** Проверенное имя вариации: каталожное или экспортируемое оформлением. */
        val variationName: String,
        /** Оформление, имена которого нарушают правило; null — нарушение в каталожных именах. */
        val appearanceId: UUID?,
        /** Название оформления [appearanceId]. */
        val appearanceName: String?,
        /** Вариация оформления (`appearance_variations.id`) у нарушения в именах оформления. */
        val appearanceVariationId: UUID?,
        /** Вариация есть хотя бы в одном оформлении компонента. */
        val inAppearances: Boolean,
        /** Нарушение правила. */
        val problem: VariationCoreProblem,
    )

    /** Отмечает запись редакции вариации [variationId]. */
    fun touchVariation(variationId: UUID) = touch { it.variations += variationId }

    /** Отмечает запись редакции стиля [styleId]. */
    fun touchStyle(styleId: UUID) = touch { it.styles += styleId }

    /** Отмечает запись редакции вариации оформления [appearanceVariationId]: она задаёт экспортируемое имя. */
    fun touchAppearanceVariation(appearanceVariationId: UUID) = touch {
        it.appearanceVariations += appearanceVariationId
    }

    /** Отмечает запись редакции значения вариации оформления [valueId]: оно задаёт экспортируемое имя стиля. */
    fun touchAppearanceVariationValue(valueId: UUID) = touch { it.appearanceVariationValues += valueId }

    /**
     * Отмечает запись редакции [entityId] таблицы [table], если она задаёт имя вариации, имя или набор стилей в
     * каталоге или имена, которые экспортирует оформление; редакции других таблиц не отмечаются.
     */
    fun touchRevision(table: ComponentRevisionTable, entityId: UUID) {
        when {
            table === VariationRevisionsTable -> touchVariation(entityId)
            table === StyleRevisionsTable -> touchStyle(entityId)
            table === AppearanceVariationRevisionsTable -> touchAppearanceVariation(entityId)
            table === AppearanceVariationValueRevisionsTable -> touchAppearanceVariationValue(entityId)
        }
    }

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
        val touchedAxes = state.appearanceVariations + valueAxes(state.appearanceVariationValues)
        val variationIds = state.variations + styleVariations(state.styles) + appearanceVariations(touchedAxes)
        if (variationIds.isEmpty()) return null
        val rows = VariationsTable.selectAll().where { VariationsTable.id inList variationIds }.toList()
        // Отказ называет прежде всего оформление, которое изменила запись, затем другие оформления, затем каталог.
        return problems(rows).minByOrNull {
            when {
                it.appearanceVariationId in touchedAxes -> 0
                it.appearanceId != null -> 1
                else -> 2
            }
        }?.let(::failure)
    }

    /**
     * Нарушения вариаций [rows] (`VariationsTable`) по выбранному релизу Core: сначала по каталожным именам каждой
     * вариации, затем по именам, которые экспортирует каждое оформление с этой вариацией (имя в оформлении, а при
     * пустом — каталожное, `AppearanceEditorRules.axisName`, как в `ComponentConfigBuilder`). Пропсы ядра читаются
     * одним запросом на все компоненты, стили и оформления — только у вариаций компонентов, для которых пропсы есть.
     */
    fun problems(rows: List<ResultRow>): Sequence<Problem> {
        val props = coreProps(rows.mapTo(linkedSetOf()) { it[VariationsTable.componentId] })
        val checked = rows.filter { it[VariationsTable.componentId] in props }
        if (checked.isEmpty()) return emptySequence()
        val ids = checked.map { it[VariationsTable.id] }
        val stylesByVariation = ComponentStylesTable.selectAll()
            .where { ComponentStylesTable.variationId inList ids }
            .groupBy({ it[ComponentStylesTable.variationId] }, { it[ComponentStylesTable.name].trim() })
        val axes = AppearanceVariationsTable.join(
            ComponentAppearancesTable,
            JoinType.INNER,
            AppearanceVariationsTable.appearanceId,
            ComponentAppearancesTable.id,
        ).selectAll().where { AppearanceVariationsTable.variationId inList ids }
            .orderBy(AppearanceVariationsTable.appearanceId)
            .toList()
        val axesByVariation = axes.groupBy { it[AppearanceVariationsTable.variationId] }
        val valuesByAxis = exportedValues(axes.map { it[AppearanceVariationsTable.id] })
        return checked.asSequence().flatMap { row ->
            val id = row[VariationsTable.id]
            val componentId = row[VariationsTable.componentId]
            val core = props[componentId]
            val catalogName = row[VariationsTable.name].trim()
            val variationAxes = axesByVariation[id].orEmpty()
            val catalog = VariationCoreRules.problem(core, catalogName, stylesByVariation[id].orEmpty())?.let {
                Problem(id, componentId, catalogName, null, null, null, variationAxes.isNotEmpty(), it)
            }
            val exported = variationAxes.asSequence().mapNotNull { axis ->
                val displayName = axis[AppearanceVariationsTable.displayName]
                val name = AppearanceEditorRules.axisName(displayName, catalogName).trim()
                val styles = valuesByAxis[axis[AppearanceVariationsTable.id]].orEmpty()
                VariationCoreRules.problem(core, name, styles)?.let {
                    Problem(
                        id,
                        componentId,
                        name,
                        axis[AppearanceVariationsTable.appearanceId],
                        axis[ComponentAppearancesTable.name],
                        axis[AppearanceVariationsTable.id],
                        inAppearances = true,
                        problem = it,
                    )
                }
            }
            listOfNotNull(catalog).asSequence() + exported
        }
    }

    /** Имена значений, которые экспортируют вариации оформления [axisIds], по порядку значений. */
    private fun exportedValues(axisIds: List<UUID>): Map<UUID, List<String>> = if (axisIds.isEmpty()) {
        emptyMap()
    } else {
        AppearanceVariationValuesTable.innerJoin(ComponentStylesTable).selectAll()
            .where { AppearanceVariationValuesTable.appearanceVariationId inList axisIds }
            .sortedBy { it[AppearanceVariationValuesTable.position] }
            .groupBy({ it[AppearanceVariationValuesTable.appearanceVariationId] }) {
                AppearanceEditorRules.axisName(
                    it[AppearanceVariationValuesTable.displayName],
                    it[ComponentStylesTable.name],
                ).trim()
            }
    }

    /** Вариации каталога у вариаций оформления [axisIds] (в том числе удалённых этой транзакцией). */
    private fun appearanceVariations(axisIds: Set<UUID>): Set<UUID> = if (axisIds.isEmpty()) {
        emptySet()
    } else {
        StableAppearanceVariationsTable.selectAll().where { StableAppearanceVariationsTable.id inList axisIds }
            .mapTo(linkedSetOf()) { it[StableAppearanceVariationsTable.variationId] }
    }

    /** Вариации оформления у значений [valueIds]. */
    private fun valueAxes(valueIds: Set<UUID>): Set<UUID> = if (valueIds.isEmpty()) {
        emptySet()
    } else {
        StableAppearanceVariationValuesTable.selectAll()
            .where { StableAppearanceVariationValuesTable.id inList valueIds }
            .mapTo(linkedSetOf()) { it[StableAppearanceVariationValuesTable.appearanceVariationId] }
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

    /**
     * Подробности нарушения для ответа записи и проблемы отчёта совместимости (ID вариации — в месте проблемы).
     * [appearanceId] — оформление, имена которого нарушают правило (только в ответе записи; в отчёте оно в месте).
     */
    fun details(variation: String, problem: VariationCoreProblem, appearanceId: UUID? = null): JsonObject =
        buildJsonObject {
            if (appearanceId != null) put("appearanceId", appearanceId.toString())
            put("variation", variation)
            put("coreProp", problem.coreProp)
            put("kind", problem.kind)
            if (problem is VariationCoreProblem.ValuesOutside) {
                put("styles", JsonArray(problem.styles.map(::JsonPrimitive)))
                put("allowed", JsonArray(problem.allowed.map(::JsonPrimitive)))
            }
        }

    private fun failure(found: Problem) = DsFailure.Unprocessable(
        VariationCoreRules.WRITE_CODE,
        "Variation \"${found.variationName}\" conflicts with core prop \"${found.problem.coreProp}\"",
        details = details(found.variationName, found.problem, found.appearanceId),
    )
}
