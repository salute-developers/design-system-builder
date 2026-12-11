package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.domain.ComponentConfig
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Builds the common component-config model from the normalized legacy schema. */
internal class ComponentConfigBuilder(
    private val platformOffsets: PlatformParamOffsets = PlatformParamOffsets(),
) {
    fun build(
        appearance: ConfigAppearance,
        exported: Boolean,
        underived: MutableSet<String>,
        withPlatformOffsets: Boolean = false,
        editorIds: Boolean = false,
    ): ComponentConfig {
        val roles = AppearanceAxisRoleStore.load(listOf(appearance.id))[appearance.id]
        val axes = axes(appearance.id, roles?.colorScheme)
        val stateNames = stateNames()
        // Смещения из поправок отдаёт только выгрузка: чтение одного конфига и сравнение в импорте их не видят.
        val offsets =
            if (withPlatformOffsets) platformOffsets.load(appearance.id) else PlatformParamOffsets.Offsets.EMPTY
        val invariants = valueRows(appearance, invariant = true, stateNames = stateNames, offsets = offsets.invariant)
        val variationValues =
            valueRows(appearance, invariant = false, stateNames = stateNames, offsets = offsets.variation)
        val combinations = combinations(appearance, axes, stateNames, exported)
        val where = "${camelToKebab(appearance.componentName)}.${appearance.name ?: "default"}"
        val idOf: (ConfigAxis) -> String = { if (exported) it.name else it.variationId.toString() }

        return ComponentConfig(
            rootVariationId = axes.firstOrNull { it.variationId == roles?.root }?.let(idOf),
            colorSchemeVariationId = axes.firstOrNull { it.colorScheme }?.let(idOf),
            invariants = properties(invariants, where, exported, underived),
            defaults = axes.mapNotNull { axis ->
                val value = axis.values.firstOrNull { it.styleId == axis.defaultStyleId } ?: return@mapNotNull null
                ComponentConfig.Default(idOf(axis), axisScalar(axis, value.name))
            },
            variations = axes.map { axis ->
                ComponentConfig.Variation(
                    idOf(axis),
                    axis.name,
                    axis.values.flatMap { value ->
                        val own = variationValues.filter { it.styleId == value.styleId }
                        val direct = ComponentConfig.VariationValue(
                            value.name,
                            properties = properties(own, where, exported, underived),
                            authoredId = value.authoredId.takeIf { exported },
                            styleId = value.styleId.toString().takeIf { editorIds },
                        )
                        val crossed = combinations.filter { it.ownerStyleId == value.styleId }.map { combination ->
                            ComponentConfig.VariationValue(
                                value.name,
                                targets = listOf(crossedTarget(axes, combination.members, value.styleId, idOf)),
                                properties = properties(
                                    combination.rows,
                                    where,
                                    exported,
                                    underived,
                                    allowStateOnly = true,
                                ),
                                authoredId = combination.authoredId.takeIf { exported },
                                styleId = value.styleId.toString().takeIf { editorIds },
                            )
                        }
                        listOf(direct) + crossed
                    },
                    axis.declaredType.takeIf { exported },
                    variationId = axis.variationId.toString().takeIf { editorIds },
                )
            },
        )
    }

    private fun axes(appearanceId: UUID, colorScheme: UUID?): List<ConfigAxis> {
        val rows = AppearanceVariationsTable.innerJoin(VariationsTable).selectAll()
            .where { AppearanceVariationsTable.appearanceId eq appearanceId }
            .orderBy(AppearanceVariationsTable.position)
            .toList()
        // Значения всех вариаций оформления одним запросом, а не по запросу на вариацию.
        val values = chunkedSelect(rows.map { it[AppearanceVariationsTable.id] }) { ids ->
            AppearanceVariationValuesTable.innerJoin(ComponentStylesTable).selectAll()
                .where { AppearanceVariationValuesTable.appearanceVariationId inList ids }
                .orderBy(AppearanceVariationValuesTable.position)
                .toList()
        }.sortedBy { it[AppearanceVariationValuesTable.position] }
            .groupBy({ it[AppearanceVariationValuesTable.appearanceVariationId] }) {
                ConfigAxisValue(
                    it[AppearanceVariationValuesTable.styleId],
                    AppearanceEditorRules.axisName(
                        it[AppearanceVariationValuesTable.displayName],
                        it[ComponentStylesTable.name],
                    ),
                    it[AppearanceVariationValuesTable.authoredId],
                )
            }
        return rows.map { row ->
            ConfigAxis(
                row[AppearanceVariationsTable.variationId],
                AppearanceEditorRules.axisName(
                    row[AppearanceVariationsTable.displayName],
                    row[VariationsTable.name],
                ),
                row[AppearanceVariationsTable.defaultStyleId],
                row[AppearanceVariationsTable.variationId] == colorScheme,
                row[AppearanceVariationsTable.declaredType],
                values[row[AppearanceVariationsTable.id]].orEmpty(),
                row[AppearanceVariationsTable.position],
            )
        }
    }

    private fun stateNames(): Map<UUID, List<String>> {
        val names = ComponentStatesTable.selectAll().associate {
            it[ComponentStatesTable.id] to it[ComponentStatesTable.name]
        }
        return ComponentStateSetsTable.selectAll().associate { row ->
            row[ComponentStateSetsTable.id] to row[ComponentStateSetsTable.stateIds].mapNotNull(names::get).sorted()
        }
    }

    private fun valueRows(
        appearance: ConfigAppearance,
        invariant: Boolean,
        stateNames: Map<UUID, List<String>>,
        offsets: Map<UUID, String>,
    ): List<ConfigValueRow> {
        val properties = ConfigPropertiesTable(appearance.componentId)
        return if (invariant) {
            InvariantPropertyValuesTable.innerJoin(properties)
                .join(
                    ComponentTokensTable,
                    JoinType.LEFT,
                    additionalConstraint = { InvariantPropertyValuesTable.tokenId eq ComponentTokensTable.id },
                )
                .selectAll().where {
                    (InvariantPropertyValuesTable.designSystemId eq appearance.designSystemId) and
                        (InvariantPropertyValuesTable.componentId eq appearance.componentId) and
                        (InvariantPropertyValuesTable.appearanceId eq appearance.id)
                }.orderBy(
                    properties.name to SortOrder.ASC,
                    InvariantPropertyValuesTable.position to SortOrder.ASC,
                ).map { valueRow(it, properties, true, stateNames, offsets) }
        } else {
            VariationPropertyValuesTable.innerJoin(properties)
                .join(
                    ComponentTokensTable,
                    JoinType.LEFT,
                    additionalConstraint = { VariationPropertyValuesTable.tokenId eq ComponentTokensTable.id },
                )
                .selectAll().where {
                    (VariationPropertyValuesTable.designSystemId eq appearance.designSystemId) and
                        (VariationPropertyValuesTable.appearanceId eq appearance.id)
                }
                .orderBy(
                    properties.name to SortOrder.ASC,
                    VariationPropertyValuesTable.styleId to SortOrder.ASC,
                    VariationPropertyValuesTable.position to SortOrder.ASC,
                ).map { valueRow(it, properties, false, stateNames, offsets) }
        }
    }

    private fun valueRow(
        row: ResultRow,
        properties: PropertyCatalogTable,
        invariant: Boolean,
        states: Map<UUID, List<String>>,
        offsets: Map<UUID, String>,
    ): ConfigValueRow {
        val propertyId = row[properties.id]
        val rowId = if (invariant) row[InvariantPropertyValuesTable.id] else row[VariationPropertyValuesTable.id]
        val stateSetId = if (invariant) {
            row[InvariantPropertyValuesTable.stateSetId]
        } else {
            row[VariationPropertyValuesTable.stateSetId]
        }
        return ConfigValueRow(
            propertyId,
            row[properties.name],
            row[properties.type].wireValue,
            if (invariant) null else row[VariationPropertyValuesTable.styleId],
            if (invariant) row[InvariantPropertyValuesTable.value] else row[VariationPropertyValuesTable.value],
            if (invariant) row[InvariantPropertyValuesTable.alpha] else row[VariationPropertyValuesTable.alpha],
            if (invariant) {
                row[InvariantPropertyValuesTable.adjustment]
            } else {
                row[VariationPropertyValuesTable.adjustment]
            } ?: offsets[rowId],
            if (invariant) row[InvariantPropertyValuesTable.position] else row[VariationPropertyValuesTable.position],
            row.referencedName(),
            row.getOrNull(ComponentTokensTable.type),
            states[stateSetId].orEmpty(),
        )
    }

    private fun combinations(
        appearance: ConfigAppearance,
        axes: List<ConfigAxis>,
        states: Map<UUID, List<String>>,
        exported: Boolean,
    ): List<ConfigCombination> {
        val properties = ConfigPropertiesTable(appearance.componentId)
        val values = StyleCombinationsTable.innerJoin(properties)
            .join(
                ComponentTokensTable,
                JoinType.LEFT,
                additionalConstraint = { StyleCombinationsTable.tokenId eq ComponentTokensTable.id },
            )
            .selectAll().where {
                (StyleCombinationsTable.designSystemId eq appearance.designSystemId) and
                    (StyleCombinationsTable.appearanceId eq appearance.id)
            }.toList()
        val byKey = values.groupBy { it[StyleCombinationsTable.combinationKey] }
        val storedMembers = storedMembers(values)
        val declared = declaredCombinations(appearance.id)
        // Declared order first; undeclared keys sorted so the export does not depend on physical row order.
        val keys = (declared.map { it.first } + byKey.keys.sorted()).distinct()
        return keys.mapNotNull { key ->
            val declaration = declared.firstOrNull { it.first == key }
            val stored = effectiveNames(declaration?.third ?: storedMembers[key].orEmpty(), axes)
            // Stored member order follows random style ids; the export orders them by axis, then by name,
            // so that the same configuration is exported identically whatever ids the rows received.
            val members = if (exported) {
                val axisPosition = axes.associate { it.variationId to it.position }
                stored.sortedWith(
                    compareBy({ axisPosition[it.variationId] ?: Int.MAX_VALUE }, { it.styleName }),
                )
            } else {
                stored
            }
            val owner = owner(members, axes, exported) ?: return@mapNotNull null
            ConfigCombination(
                owner.styleId,
                members,
                byKey[key].orEmpty().sortedWith(
                    compareBy({ it[properties.name] }, { it[StyleCombinationsTable.position] }),
                ).map { row ->
                    ConfigValueRow(
                        row[properties.id], row[properties.name],
                        row[properties.type].wireValue, null,
                        row.combinationValue(), row[StyleCombinationsTable.alpha],
                        row[StyleCombinationsTable.adjustment], row[StyleCombinationsTable.position],
                        row.referencedName(), row.getOrNull(ComponentTokensTable.type),
                        states[row[StyleCombinationsTable.stateSetId]].orEmpty(),
                    )
                },
                declaration?.second,
            )
        }
    }

    /**
     * Участники всех сочетаний оформления по ключу сочетания — одним запросом. Представление участников
     * разрешает редакции коррелированным подзапросом, поэтому чтение его целиком на каждый ключ давало
     * O(ключи × участники дизайн-системы) индексных сканирований.
     */
    private fun storedMembers(values: List<ResultRow>): Map<String, List<ConfigMember>> {
        val keyOf = values.associate { it[StyleCombinationsTable.id] to it[StyleCombinationsTable.combinationKey] }
        return chunkedSelect(keyOf.keys.toList()) { ids ->
            StyleCombinationMembersTable.innerJoin(ComponentStylesTable).selectAll()
                .where { StyleCombinationMembersTable.combinationId inList ids }
                .toList()
        }.groupBy({ keyOf.getValue(it[StyleCombinationMembersTable.combinationId]) }, ::combinationMember)
            // Порядок строк зависит от плана запроса и от деления id на части: участники упорядочиваются здесь,
            // по тексту id стиля (так же, как Postgres сравнивает uuid), чтобы чтение конфига было детерминированным.
            .mapValues { (_, members) -> members.distinctBy { it.styleId }.sortedBy { it.styleId.toString() } }
    }

    /** Объявленные сочетания оформления в порядке объявления: ключ, authored id и участники по позиции. */
    private fun declaredCombinations(appearanceId: UUID): List<Triple<String, String?, List<ConfigMember>>> {
        val rows = AppearanceCombinationsTable.selectAll()
            .where { AppearanceCombinationsTable.appearanceId eq appearanceId }
            .orderBy(AppearanceCombinationsTable.position).toList()
        val members = chunkedSelect(rows.map { it[AppearanceCombinationsTable.id] }) { ids ->
            AppearanceCombinationMembersTable.innerJoin(ComponentStylesTable).selectAll()
                .where { AppearanceCombinationMembersTable.appearanceCombinationId inList ids }
                .orderBy(AppearanceCombinationMembersTable.position)
                .toList()
        }.sortedBy { it[AppearanceCombinationMembersTable.position] }
            .groupBy({ it[AppearanceCombinationMembersTable.appearanceCombinationId] }, ::declaredMember)
        return rows.map { row ->
            Triple(
                row[AppearanceCombinationsTable.combinationKey],
                row[AppearanceCombinationsTable.authoredId],
                members[row[AppearanceCombinationsTable.id]].orEmpty(),
            )
        }
    }

    /** Подставляет действующие имена значений оформления вместо имён стилей каталога. */
    private fun effectiveNames(members: List<ConfigMember>, axes: List<ConfigAxis>): List<ConfigMember> {
        val names = axes.flatMap { axis -> axis.values.map { it.styleId to it.name } }.toMap()
        return members.map { it.copy(styleName = names[it.styleId] ?: it.styleName) }
    }

    /** Выборка по списку id частями, чтобы число параметров запроса не упиралось в предел драйвера. */
    private fun <T> chunkedSelect(ids: List<UUID>, select: (List<UUID>) -> List<T>): List<T> =
        ids.distinct().chunked(ID_CHUNK).flatMap(select)

    private fun combinationMember(row: ResultRow) = ConfigMember(
        row[StyleCombinationMembersTable.styleId],
        row[ComponentStylesTable.variationId],
        row[ComponentStylesTable.name],
    )

    private fun declaredMember(row: ResultRow) = ConfigMember(
        row[AppearanceCombinationMembersTable.styleId],
        row[ComponentStylesTable.variationId],
        row[ComponentStylesTable.name],
    )

    private fun owner(members: List<ConfigMember>, axes: List<ConfigAxis>, exported: Boolean): ConfigMember? {
        members.firstOrNull { member -> axes.any { it.colorScheme && it.variationId == member.variationId } }?.let {
            return it
        }
        return if (exported) {
            members.maxByOrNull { member -> axes.firstOrNull { it.variationId == member.variationId }?.position ?: -1 }
        } else {
            members.minByOrNull { it.styleId.toString() }
        }
    }

    private fun properties(
        rows: List<ConfigValueRow>,
        where: String,
        exported: Boolean,
        underived: MutableSet<String>,
        allowStateOnly: Boolean = false,
    ): Map<String, ComponentConfig.Property> =
        rows.groupBy { it.propertyName }.toSortedMap().mapNotNull { (name, values) ->
            val base = values.firstOrNull { it.states.isEmpty() }
                ?: if (allowStateOnly) {
                    values.first().copy(
                        value = null,
                        tokenName = null,
                        tokenType = null,
                        alpha = null,
                        adjustment = null,
                    )
                } else {
                    return@mapNotNull null
                }
            name to property(base, values, where, exported, underived)
        }.toMap(linkedMapOf())

    private fun property(
        base: ConfigValueRow,
        rows: List<ConfigValueRow>,
        where: String,
        exported: Boolean,
        underived: MutableSet<String>,
    ): ComponentConfig.Property {
        val type = derivedType(base, "$where.${base.propertyName}", underived)
        return ComponentConfig.Property(
            base.propertyId.toString().takeUnless { exported },
            type,
            // Имя токена по `token_id` важнее текста: токен мог быть переименован после записи значения.
            restored(base.tokenName ?: base.value, type),
            base.alpha?.let(::number),
            base.adjustment?.let(::number),
            rows.filter { it.states.isNotEmpty() }.sortedBy { it.position }.map { row ->
                val stateType = derivedType(row, "$where.${row.propertyName}", underived)
                ComponentConfig.State(
                    row.states,
                    restored(row.tokenName ?: row.value, stateType),
                    row.alpha?.let(::number),
                    stateType.takeIf { it != type },
                )
            },
        )
    }

    /** Значение комбинации: пустой текст обязательного значения — пустая ссылка после удаления токена, как `null`. */
    private fun ResultRow.combinationValue(): String? = this[StyleCombinationsTable.value].takeUnless(String::isEmpty)

    private fun derivedType(row: ConfigValueRow, where: String, underived: MutableSet<String>): String {
        if (row.propertyType == "color" && row.tokenName != null && row.tokenType == null) underived += where
        return if (row.propertyType == "color" && row.tokenType == "gradient") "gradient" else row.propertyType
    }

    private fun restored(value: String?, type: String): ComponentConfig.Scalar = when {
        value == null -> ComponentConfig.Scalar.Null
        type in numericTypes && value.toDoubleOrNull() != null -> number(value)
        type == "boolean" && value in setOf("true", "false") -> ComponentConfig.Scalar.BooleanValue(value.toBoolean())
        else -> ComponentConfig.Scalar.Text(value)
    }

    private fun number(value: String) = ComponentConfig.Scalar.Number(value)

    /** Координаты пересечения в выгрузке: остальные стили сочетания по их осям. */
    private fun crossedTarget(
        axes: List<ConfigAxis>,
        members: List<ConfigMember>,
        ownerStyleId: UUID,
        idOf: (ConfigAxis) -> String,
    ) = ComponentConfig.Target(
        members.filter { it.styleId != ownerStyleId }.map { member ->
            val targetAxis = axes.firstOrNull { it.variationId == member.variationId }
            ComponentConfig.TargetProperty(
                targetAxis?.let(idOf) ?: member.variationId.toString(),
                targetAxis?.let { axisScalar(it, member.styleName) } ?: ComponentConfig.Scalar.Text(member.styleName),
            )
        },
    )

    private fun axisScalar(axis: ConfigAxis, value: String): ComponentConfig.Scalar {
        val names = axis.values.map { it.name }.toSet()
        return if (names == setOf("true", "false")) {
            ComponentConfig.Scalar.BooleanValue(value.toBoolean())
        } else {
            ComponentConfig.Scalar.Text(value)
        }
    }

    private companion object {
        val numericTypes = setOf("dimension", "float", "integer")
        const val ID_CHUNK = 1_000
    }
}

internal data class ConfigAppearance(
    val id: UUID,
    val designSystemId: UUID,
    val componentId: UUID,
    val componentName: String,
    val name: String?,
)

private data class ConfigAxis(
    val variationId: UUID,
    val name: String,
    val defaultStyleId: UUID?,
    val colorScheme: Boolean,
    val declaredType: String?,
    val values: List<ConfigAxisValue>,
    val position: Int,
)

private data class ConfigAxisValue(val styleId: UUID, val name: String, val authoredId: String?)

/** Имя токена ссылки строки значения по `token_id`, как его видят потребители конфигурации. */
private fun ResultRow.referencedName() =
    referenceName(getOrNull(ComponentTokensTable.name), getOrNull(ComponentTokensTable.type))

private data class ConfigValueRow(
    val propertyId: UUID,
    val propertyName: String,
    val propertyType: String,
    val styleId: UUID?,
    val value: String?,
    val alpha: String?,
    val adjustment: String?,
    val position: Int,
    val tokenName: String?,
    val tokenType: String?,
    val states: List<String>,
)

private data class ConfigMember(val styleId: UUID, val variationId: UUID, val styleName: String)

private data class ConfigCombination(
    val ownerStyleId: UUID,
    val members: List<ConfigMember>,
    val rows: List<ConfigValueRow>,
    val authoredId: String?,
)

internal fun camelToKebab(value: String): String = value
    .replace(Regex("([a-z0-9])([A-Z])"), "\$1-\$2")
    .replace(Regex("([A-Z])([A-Z][a-z])"), "\$1-\$2")
    .lowercase()

internal fun techToCamelCase(value: String): String = value.split('.', '-').joinToString("") {
    it.replaceFirstChar(Char::uppercase)
}
