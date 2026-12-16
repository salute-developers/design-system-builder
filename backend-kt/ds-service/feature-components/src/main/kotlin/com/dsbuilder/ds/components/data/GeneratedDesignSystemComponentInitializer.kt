package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.domain.EnumPropertyRules
import com.dsbuilder.ds.components.domain.PropertyDefinition
import com.dsbuilder.ds.components.domain.RootCandidate
import com.dsbuilder.ds.components.domain.StoredPropertyValue
import com.dsbuilder.ds.components.domain.fallbackRoot
import com.dsbuilder.ds.core.application.DesignSystemComponentInitializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.insertReturning
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.UUID

/** Заполняет новую дизайн-систему компонентными конфигурациями из ресурса ds-service. */
class GeneratedDesignSystemComponentInitializer(
    private val seedResource: String = "component-seeds.json",
) : DesignSystemComponentInitializer {
    override suspend fun initialize(designSystemId: UUID, composeReleaseId: UUID?, channel: String?) {
        if (StableDesignSystemComponentsTable.selectAll().where {
                StableDesignSystemComponentsTable.designSystemId eq designSystemId
            }.limit(1).any()
        ) {
            return
        }
        seedBaseline(designSystemId)
    }

    internal fun checkSeedTokens(available: Map<String, UUID>) {
        for (component in seeds.components) {
            component.values().mapNotNull(ValueSeed::token).firstOrNull { it !in available }?.let {
                throw com.dsbuilder.ds.core.application.DesignSystemInitializationException(
                    com.dsbuilder.ds.core.application.DsFailure.Unprocessable(
                        "WEB_SEED_INVALID",
                        "В стартовом пакете Web компонент ${component.name} ссылается на отсутствующий токен $it.",
                    ),
                )
            }
        }
    }

    /** Проверяет полный Web-пакет и записывает стили только после разрешения всех ссылок. */
    internal fun seedBaseline(
        designSystemId: UUID,
        tokens: Map<String, UUID> = componentSeedTokens(designSystemId),
        saveDependencies: Boolean = false,
    ): List<String> {
        val validation = validate(seeds.components, tokens, draftTokens = false)
        val context = validation.context ?: return validation.missing
        val writer = ComponentSeedBatchWriter.baseline(designSystemId)
        val written = seeds.components.filterNot { it.onlySkippedValues(context) }
        written.forEach { seed -> insertComponent(designSystemId, seed, context, writer) }
        writer.flush()
        if (saveDependencies) {
            seeds.dependencies.forEach { dependency ->
                saveWebSeedDependency(
                    designSystemId,
                    context.components.getValue(dependency.parent),
                    context.components.getValue(dependency.child),
                    dependency.type,
                    dependency.order,
                )
            }
        } else {
            insertDependencies(context, written.map(ComponentSeed::name).toSet())
        }
        return emptyList()
    }

    /** Шаблоны web-компонентов: имя компонента и имена компонентов, от которых он зависит по шаблону. */
    internal fun templates(): Map<String, List<String>> = seeds.components.associate { seed ->
        seed.name to seeds.dependencies.filter { it.parent == seed.name }.map(DependencySeed::child).distinct()
    }

    /**
     * Раскладывает шаблоны компонентов [names] в текущий черновик существующей ДС. Компоненты из [linked] уже имеют
     * связь с ДС (восстановленную), поэтому для них связь не создаётся. Возвращает недостающие метаданные и токены;
     * при непустом списке ничего не записывается.
     */
    internal fun seedIntoDraft(designSystemId: UUID, names: List<String>, linked: Set<String>): List<String> {
        val selected = names.map { name -> seeds.components.single { it.name == name } }
        // Токены берутся в состоянии текущего черновика: после создания ДС их могли добавить или переименовать.
        val tokens = ComponentTokensTable.selectAll().where { ComponentTokensTable.designSystemId eq designSystemId }
            .associate { it[ComponentTokensTable.name] to it[ComponentTokensTable.id] }
        val validation = validate(selected, tokens, draftTokens = true)
        val context = validation.context ?: return validation.missing
        val writer = ComponentSeedBatchWriter.draft(designSystemId)
        val written = selected.filterNot { it.onlySkippedValues(context) }
        written.forEach { seed -> insertComponent(designSystemId, seed, context, writer, link = seed.name !in linked) }
        writer.flush()
        insertDependencies(context, written.map(ComponentSeed::name).toSet())
        return emptyList()
    }

    private class SeedValidation(val context: SeedContext?, val missing: List<String>)

    /**
     * У шаблона есть значения, и все они пропускаются: такой компонент не создаётся пустым. Компонент без значений в
     * шаблоне создаётся как раньше.
     */
    private fun ComponentSeed.onlySkippedValues(context: SeedContext): Boolean {
        val values = values()
        val skipped = values.isNotEmpty() && values.all { context.skipReason(name, it) != null }
        if (skipped) log.warn("Component seed is skipped: {}: every value is skipped", name)
        return skipped
    }

    /**
     * Проверяет шаблоны [selected] по метаданным стенда и токенам [tokens]. Токены проверяются только у значений,
     * которые будут записаны. При [draftTokens] токены взяты из черновика пользователя: недостающий токен
     * возвращается списком, а не считается ошибкой ресурса сидов.
     */
    private fun validate(
        selected: List<ComponentSeed>,
        tokens: Map<String, UUID>,
        draftTokens: Boolean,
    ): SeedValidation {
        // Seeds describe the web layer: components of other platforms share names but not identity.
        val components = ComponentsTable.selectAll().where { ComponentsTable.platform eq ComponentPlatformDb.WEB }
            .associate { it[ComponentsTable.name] to it[ComponentsTable.id] }
        val selectedNames = selected.map(ComponentSeed::name).toSet()
        val requiredComponents = selectedNames + seeds.dependencies.filter { it.parent in selectedNames }
            .map(DependencySeed::child)
        val missingComponents = requiredComponents.filterNot(components::containsKey)
        if (missingComponents.isNotEmpty()) return SeedValidation(null, missingComponents.sorted())

        val rows = PropertiesTable.selectAll().mapNotNull { row ->
            row[PropertiesTable.componentId]?.let { componentId ->
                PropertyKey(componentId, row[PropertiesTable.name]) to row
            }
        }
        val properties = rows.associate { (key, row) -> key to row[PropertiesTable.id] }
        val enums = rows.filter { (_, row) -> row[PropertiesTable.type] == PropertyTypeDb.ENUM }
            .associate { (key, row) -> key to EnumValueGuard.definition(row) }
        val states = ComponentStatesTable.selectAll().where {
            ComponentStatesTable.componentId.isNull() and (ComponentStatesTable.previewOnly eq false)
        }
            .associate { it[ComponentStatesTable.name] to it[ComponentStatesTable.id] }
        val params = PropertyPlatformParamsTable.selectAll().associate { row ->
            ParamKey(
                row[PropertyPlatformParamsTable.propertyId],
                row[PropertyPlatformParamsTable.platform].wireValue,
                row[PropertyPlatformParamsTable.name],
            ) to row[PropertyPlatformParamsTable.id]
        }

        val context = SeedContext(components, properties, tokens, states, params, enums)
        val missingMetadata = mutableListOf<String>()
        val invalidSeedReferences = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val missingTokens = mutableListOf<MissingToken>()
        selected.forEach { seed ->
            val componentId = components.getValue(seed.name)
            validateSeed(
                seed,
                componentId,
                context,
                SeedProblems(missingMetadata, invalidSeedReferences, skipped, missingTokens),
            )
        }
        // Токен черновика пользователь мог удалить: это недостающие данные, а не ошибка ресурса сидов.
        val draftMissing = if (draftTokens) missingTokens.map { "${it.component} token '${it.token}'" } else emptyList()
        if (!draftTokens) {
            invalidSeedReferences += missingTokens.map { "${it.component}.${it.property} token '${it.token}'" }
        }
        if (draftMissing.isEmpty() && invalidSeedReferences.isNotEmpty()) {
            throw com.dsbuilder.ds.core.application.DesignSystemInitializationException(
                com.dsbuilder.ds.core.application.DsFailure.Unprocessable(
                    "WEB_SEED_INVALID",
                    "Некорректная ссылка в стартовом пакете Web: ${invalidSeedReferences.first()}.",
                ),
            )
        }
        val missing = draftMissing.ifEmpty { missingMetadata }
        if (missing.isNotEmpty()) return SeedValidation(null, missing.distinct().sorted())
        // Свойство сидов, которого ещё нет в базе (импорт меты не выполнен), не останавливает инициализацию: его
        // значения и связи пропускаются, остальное записывается.
        skipped.distinct().sorted().forEach { log.warn("Component seed value is skipped: {}", it) }
        return SeedValidation(context, emptyList())
    }

    /**
     * Списки проблем проверки сидов: недостающие метаданные, ошибки ресурса, пропускаемые значения и недостающие
     * токены записываемых значений.
     */
    private class SeedProblems(
        val missingMetadata: MutableList<String>,
        val invalidSeedReferences: MutableList<String>,
        val skipped: MutableList<String>,
        val missingTokens: MutableList<MissingToken>,
    )

    /** Токен [token], на который ссылается записываемое значение свойства [property] шаблона [component]. */
    private data class MissingToken(val component: String, val property: String, val token: String)

    private fun validateSeed(seed: ComponentSeed, componentId: UUID, context: SeedContext, problems: SeedProblems) {
        val axes = seed.variations.associateBy(VariationSeed::name)
        val styles = seed.variations.flatMap { variation ->
            variation.styles.map { style -> StyleKey(variation.name, style.name) }
        }.toSet()
        seed.propertyVariations.forEach { binding ->
            if (PropertyKey(componentId, binding.property) !in context.properties) {
                problems.skipped += "${seed.name}.${binding.property}: property is not in the database"
            }
            if (binding.variation !in axes) problems.invalidSeedReferences += "${seed.name}.${binding.variation}"
        }
        seed.appearances.forEach { appearance ->
            validateAppearance(seed, appearance, componentId, axes, styles, context, problems)
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongParameterList", "NestedBlockDepth")
    private fun validateAppearance(
        seed: ComponentSeed,
        appearance: AppearanceSeed,
        componentId: UUID,
        axes: Map<String, VariationSeed>,
        styles: Set<StyleKey>,
        context: SeedContext,
        problems: SeedProblems,
    ) {
        val invalidSeedReferences = problems.invalidSeedReferences
        val declared = appearance.variations ?: seed.variations.map(VariationSeed::name)
        declared.filterNot(axes::containsKey)
            .forEach { invalidSeedReferences += "${seed.name}.${appearance.name}.$it" }
        appearance.defaults.forEach { (axis, style) ->
            if (axis !in declared || StyleKey(axis, style) !in styles) {
                invalidSeedReferences += "${seed.name}.${appearance.name}.$axis.$style"
            }
        }
        appearance.values.forEach { (axis, byStyle) ->
            if (axis !in declared) invalidSeedReferences += "${seed.name}.${appearance.name}.$axis"
            byStyle.forEach { (style, values) ->
                if (StyleKey(axis, style) !in styles) invalidSeedReferences += "${seed.name}.$axis.$style"
                values.forEach {
                    validateValue(seed.name, componentId, it, context, problems)
                }
            }
        }
        appearance.invariants.forEach {
            validateValue(seed.name, componentId, it, context, problems)
        }
        appearance.combinations.forEach { combination ->
            validateValue(seed.name, componentId, combination, context, problems)
            combination.styles.forEach { (axis, style) ->
                if (StyleKey(axis, style) !in styles) invalidSeedReferences += "${seed.name}.$axis.$style"
            }
        }
    }

    private fun validateValue(
        component: String,
        componentId: UUID,
        value: ValueSeed,
        context: SeedContext,
        problems: SeedProblems,
    ) {
        val propertyId = context.properties[PropertyKey(componentId, value.prop)]
        // Пропускаемое значение не записывается: его токен и состояния не проверяются и не блокируют шаблон.
        context.skipReason(component, value)?.let {
            problems.skipped += "$component.${value.prop}: $it"
            return
        }
        value.token?.takeUnless(context.tokens::containsKey)
            ?.let { problems.missingTokens += MissingToken(component, value.prop, it) }
        value.stateNames().filterNot(context.states::containsKey)
            .forEach { problems.invalidSeedReferences += "$component.${value.prop} state '$it'" }
        if (propertyId != null) {
            value.adjust.forEach { adjustment ->
                if (ParamKey(propertyId, adjustment.platform, adjustment.param) !in context.params) {
                    problems.missingMetadata +=
                        "$component.${value.prop} param '${adjustment.platform}:${adjustment.param}'"
                }
            }
        }
    }

    private fun insertComponent(
        designSystemId: UUID,
        seed: ComponentSeed,
        context: SeedContext,
        writer: ComponentSeedBatchWriter,
        link: Boolean = true,
    ) {
        val componentId = context.components.getValue(seed.name)
        if (link) {
            val linkId = writer.stable(
                StableDesignSystemComponentsTable,
                StableDesignSystemComponentsTable.id,
                StableDesignSystemComponentsTable.createdAt,
            ) {
                it[StableDesignSystemComponentsTable.designSystemId] = designSystemId
                it[StableDesignSystemComponentsTable.componentId] = componentId
            }
            writer.revision(DesignSystemComponentRevisionsTable, DesignSystemComponentRevisionsTable.entityId, linkId)
        }

        val variations = seed.variations.associate { variation ->
            val id = writer.stable(StableVariationsTable, StableVariationsTable.id, StableVariationsTable.createdAt) {
                it[StableVariationsTable.designSystemId] = designSystemId
                it[StableVariationsTable.componentId] = componentId
            }
            writer.revision(VariationRevisionsTable, VariationRevisionsTable.entityId, id) { statement ->
                statement[name] = variation.name
                statement[description] = variation.description.orEmpty()
            }
            variation.name to id
        }
        seed.propertyVariations.mapNotNull { binding ->
            context.propertyOrNull(seed.name, binding.property)?.let { it to variations.getValue(binding.variation) }
        }.distinct().forEach { (propertyId, variationId) ->
            writer.stable(
                StablePropertyVariationsTable,
                StablePropertyVariationsTable.id,
                StablePropertyVariationsTable.createdAt,
            ) {
                it[StablePropertyVariationsTable.propertyId] = propertyId
                it[StablePropertyVariationsTable.variationId] = variationId
                it[StablePropertyVariationsTable.designSystemId] = designSystemId
            }
        }

        val styles = seed.variations.flatMap { variation ->
            variation.styles.map { style ->
                val id = writer.stable(StableStylesTable, StableStylesTable.id, StableStylesTable.createdAt) {
                    it[StableStylesTable.designSystemId] = designSystemId
                    it[variationId] = variations.getValue(variation.name)
                }
                writer.revision(StyleRevisionsTable, StyleRevisionsTable.entityId, id) { statement ->
                    statement[name] = style.name
                    statement[description] = style.description.orEmpty()
                }
                StyleKey(variation.name, style.name) to id
            }
        }.toMap()

        insertAppearances(designSystemId, seed, componentId, variations, styles, context, writer)
    }

    /** Конфигурация по умолчанию — оформление с именем компонента, а при его отсутствии первое. */
    @Suppress("LongParameterList")
    private fun insertAppearances(
        designSystemId: UUID,
        seed: ComponentSeed,
        componentId: UUID,
        variations: Map<String, UUID>,
        styles: Map<StyleKey, UUID>,
        context: SeedContext,
        writer: ComponentSeedBatchWriter,
    ) {
        val defaultAppearance = seed.appearances.firstOrNull { it.name.equals(seed.name, ignoreCase = true) }
            ?: seed.appearances.firstOrNull()
        seed.appearances.forEach { appearance ->
            insertAppearance(
                designSystemId, seed, appearance, componentId, variations, styles, context, writer,
                isDefault = appearance === defaultAppearance,
            )
        }
    }

    @Suppress("LongMethod", "LongParameterList")
    private fun insertAppearance(
        designSystemId: UUID,
        seed: ComponentSeed,
        appearance: AppearanceSeed,
        componentId: UUID,
        variations: Map<String, UUID>,
        styles: Map<StyleKey, UUID>,
        context: SeedContext,
        writer: ComponentSeedBatchWriter,
        isDefault: Boolean,
    ) {
        val appearanceId = writer.stable(
            StableAppearancesTable,
            StableAppearancesTable.id,
            StableAppearancesTable.createdAt,
        ) {
            it[StableAppearancesTable.designSystemId] = designSystemId
            it[StableAppearancesTable.componentId] = componentId
        }
        val declared = appearance.variations ?: seed.variations.map(VariationSeed::name)
        // Корень по тому же правилу фолбэка, что импорт и ручки осей: без него выгрузка отдаёт `rootVariationId: null`,
        // а повторная загрузка назначает корень и меняет конфигурацию.
        val root = fallbackRoot(
            declared.mapIndexed { position, axis -> RootCandidate(variations.getValue(axis), axis, position) },
            colorScheme = null,
        )
        writer.revision(AppearanceRevisionsTable, AppearanceRevisionsTable.entityId, appearanceId) { statement ->
            statement[name] = appearance.name
            statement[rootVariationId] = root
            statement[colorSchemeVariationId] = null
            statement[AppearanceRevisionsTable.isDefault] = isDefault
        }
        declared.forEachIndexed { position, axis ->
            val rowId = writer.stable(
                StableAppearanceVariationsTable,
                StableAppearanceVariationsTable.id,
                StableAppearanceVariationsTable.createdAt,
            ) {
                it[StableAppearanceVariationsTable.appearanceId] = appearanceId
                it[variationId] = variations.getValue(axis)
                it[StableAppearanceVariationsTable.designSystemId] = designSystemId
            }
            writer.revision(
                AppearanceVariationRevisionsTable,
                AppearanceVariationRevisionsTable.entityId,
                rowId,
            ) { statement ->
                statement[AppearanceVariationRevisionsTable.position] = position
                statement[defaultStyleId] = appearance.defaults[axis]?.let { styles.getValue(StyleKey(axis, it)) }
                statement[declaredType] = null
            }
            seed.variations.first { it.name == axis }.styles.forEachIndexed { stylePosition, style ->
                val valueId = writer.stable(
                    StableAppearanceVariationValuesTable,
                    StableAppearanceVariationValuesTable.id,
                    StableAppearanceVariationValuesTable.createdAt,
                ) {
                    it[appearanceVariationId] = rowId
                    it[StableAppearanceVariationValuesTable.designSystemId] = designSystemId
                }
                writer.revision(
                    AppearanceVariationValueRevisionsTable,
                    AppearanceVariationValueRevisionsTable.entityId,
                    valueId,
                ) { statement ->
                    statement[styleId] = styles.getValue(StyleKey(axis, style.name))
                    statement[AppearanceVariationValueRevisionsTable.position] = stylePosition
                    statement[authoredId] = null
                }
            }
        }

        appearance.values.forEach { (axis, byStyle) ->
            byStyle.forEach { (style, values) ->
                val positions = valuePositions(values)
                values.forEachIndexed { index, value ->
                    if (context.skipReason(seed.name, value) != null) return@forEachIndexed
                    val valueId = writer.stable(
                        StableVariationPropertyValuesTable,
                        StableVariationPropertyValuesTable.id,
                        StableVariationPropertyValuesTable.createdAt,
                    ) {
                        it[propertyId] = context.property(seed.name, value.prop)
                        it[styleId] = styles.getValue(StyleKey(axis, style))
                        it[StableVariationPropertyValuesTable.appearanceId] = appearanceId
                        it[StableVariationPropertyValuesTable.designSystemId] = designSystemId
                    }
                    writer.revision(
                        VariationPropertyValueRevisionsTable,
                        VariationPropertyValueRevisionsTable.entityId,
                        valueId,
                    ) { statement ->
                        val token = value.token?.let(context.tokens::getValue)
                        statement[tokenId] = token
                        statement[VariationPropertyValueRevisionsTable.value] = value.value.takeIf { token == null }
                        statement[alpha] = null
                        statement[adjustment] = seedOffset(value)
                        statement[position] = positions[index]
                        statement[stateSetId] = context.stateSet(value.stateNames())
                    }
                    insertVariationAdjustments(valueId, designSystemId, seed.name, value, context, writer)
                }
            }
        }
        val invariantPositions = valuePositions(appearance.invariants)
        appearance.invariants.forEachIndexed { index, value ->
            if (context.skipReason(seed.name, value) != null) return@forEachIndexed
            val valueId = writer.stable(
                StableInvariantPropertyValuesTable,
                StableInvariantPropertyValuesTable.id,
                StableInvariantPropertyValuesTable.createdAt,
            ) {
                it[propertyId] = context.property(seed.name, value.prop)
                it[StableInvariantPropertyValuesTable.designSystemId] = designSystemId
                it[StableInvariantPropertyValuesTable.componentId] = componentId
                it[StableInvariantPropertyValuesTable.appearanceId] = appearanceId
            }
            writer.revision(
                InvariantPropertyValueRevisionsTable,
                InvariantPropertyValueRevisionsTable.entityId,
                valueId,
            ) { statement ->
                val token = value.token?.let(context.tokens::getValue)
                statement[tokenId] = token
                statement[InvariantPropertyValueRevisionsTable.value] = value.value.takeIf { token == null }
                statement[alpha] = null
                statement[adjustment] = seedOffset(value)
                statement[position] = invariantPositions[index]
                statement[stateSetId] = context.stateSet(value.stateNames())
            }
            insertInvariantAdjustments(valueId, designSystemId, seed.name, value, context, writer)
        }
        appearance.combinations.forEach { combination ->
            if (context.skipReason(seed.name, combination) != null) return@forEach
            val members = combination.styles.map { (axis, style) -> styles.getValue(StyleKey(axis, style)) }
            val rowId = writer.stable(
                StableStyleCombinationsTable,
                StableStyleCombinationsTable.id,
                StableStyleCombinationsTable.createdAt,
            ) {
                it[propertyId] = context.property(seed.name, combination.prop)
                it[StableStyleCombinationsTable.appearanceId] = appearanceId
                it[StableStyleCombinationsTable.designSystemId] = designSystemId
            }
            writer.revision(
                StyleCombinationRevisionsTable,
                StyleCombinationRevisionsTable.entityId,
                rowId,
            ) { statement ->
                statement[combinationKey] = members.sorted().joinToString(",")
                statement[StyleCombinationRevisionsTable.value] = combination.value ?: combination.token.orEmpty()
                statement[tokenId] = combination.token?.let(context.tokens::getValue)
                statement[alpha] = null
                statement[adjustment] = null
                statement[position] = 0
                statement[stateSetId] = ComponentStateSetsTable.EMPTY_ID
            }
            members.forEach { styleId ->
                val memberId = writer.stable(
                    StableStyleCombinationMembersTable,
                    StableStyleCombinationMembersTable.id,
                    StableStyleCombinationMembersTable.createdAt,
                ) {
                    it[combinationId] = rowId
                    it[StableStyleCombinationMembersTable.designSystemId] = designSystemId
                }
                writer.revision(
                    StyleCombinationMemberRevisionsTable,
                    StyleCombinationMemberRevisionsTable.entityId,
                    memberId,
                ) { statement -> statement[StyleCombinationMemberRevisionsTable.styleId] = styleId }
            }
        }
        declareCombinations(designSystemId, seed, appearance, declared, appearanceId, styles, context, writer)
    }

    /**
     * Объявленные пересечения конфигурации, как их записывает импорт конфига: одно на набор стилей, по порядку
     * вариаций конфигурации и значений в них. Без объявлений выгрузка и повторная загрузка той же конфигурации
     * досоздавали бы их и меняли данные.
     */
    @Suppress("LongParameterList")
    private fun declareCombinations(
        designSystemId: UUID,
        seed: ComponentSeed,
        appearance: AppearanceSeed,
        declared: List<String>,
        appearanceId: UUID,
        styles: Map<StyleKey, UUID>,
        context: SeedContext,
        writer: ComponentSeedBatchWriter,
    ) {
        fun rank(axis: String, style: String): Pair<Int, Int> =
            declared.indexOf(axis) to seed.variations.first { it.name == axis }.styles.indexOfFirst { it.name == style }
        val ranks = compareBy<Pair<Int, Int>>({ it.first }, { it.second })
        val sets = appearance.combinations
            .filter { context.skipReason(seed.name, it) == null }
            .map { combination -> combination.styles.map { (axis, style) -> rank(axis, style) }.sortedWith(ranks) }
            .distinct()
            .sortedWith { left, right ->
                left.zip(right).firstNotNullOfOrNull { (l, r) -> ranks.compare(l, r).takeIf { it != 0 } }
                    ?: left.size.compareTo(right.size)
            }
        val byRank = appearance.combinations.flatMap { it.styles.entries }.associate { (axis, style) ->
            rank(axis, style) to styles.getValue(StyleKey(axis, style))
        }
        sets.forEachIndexed { position, set ->
            val members = set.map(byRank::getValue).sorted()
            val id = writer.stable(
                StableAppearanceCombinationsTable,
                StableAppearanceCombinationsTable.id,
                StableAppearanceCombinationsTable.createdAt,
            ) {
                it[StableAppearanceCombinationsTable.appearanceId] = appearanceId
                it[StableAppearanceCombinationsTable.designSystemId] = designSystemId
            }
            writer.revision(AppearanceCombinationRevisionsTable, AppearanceCombinationRevisionsTable.entityId, id) {
                it[AppearanceCombinationRevisionsTable.combinationKey] = members.joinToString(",")
                it[AppearanceCombinationRevisionsTable.position] = position
                it[AppearanceCombinationRevisionsTable.authoredId] = null
            }
            members.forEachIndexed { index, styleId ->
                val memberId = writer.stable(
                    StableAppearanceCombinationMembersTable,
                    StableAppearanceCombinationMembersTable.id,
                    StableAppearanceCombinationMembersTable.createdAt,
                ) {
                    it[StableAppearanceCombinationMembersTable.appearanceCombinationId] = id
                    it[StableAppearanceCombinationMembersTable.designSystemId] = designSystemId
                }
                writer.revision(
                    AppearanceCombinationMemberRevisionsTable,
                    AppearanceCombinationMemberRevisionsTable.entityId,
                    memberId,
                ) {
                    it[AppearanceCombinationMemberRevisionsTable.styleId] = styleId
                    it[AppearanceCombinationMemberRevisionsTable.position] = index
                }
            }
        }
    }

    private fun insertVariationAdjustments(
        id: UUID,
        designSystemId: UUID,
        component: String,
        value: ValueSeed,
        context: SeedContext,
        writer: ComponentSeedBatchWriter,
    ) {
        value.adjust.forEach { adjustment ->
            val adjustmentId = writer.stable(
                StableVariationPlatformParamAdjustmentsTable,
                StableVariationPlatformParamAdjustmentsTable.id,
                StableVariationPlatformParamAdjustmentsTable.createdAt,
            ) {
                it[vpvId] = id
                it[platformParamId] = context.param(component, value.prop, adjustment)
                it[StableVariationPlatformParamAdjustmentsTable.designSystemId] = designSystemId
            }
            writer.revision(
                VariationPlatformParamAdjustmentRevisionsTable,
                VariationPlatformParamAdjustmentRevisionsTable.entityId,
                adjustmentId,
            ) { statement ->
                statement[VariationPlatformParamAdjustmentRevisionsTable.value] = adjustment.value
                statement[template] = adjustment.template
            }
        }
    }

    private fun insertInvariantAdjustments(
        id: UUID,
        designSystemId: UUID,
        component: String,
        value: ValueSeed,
        context: SeedContext,
        writer: ComponentSeedBatchWriter,
    ) {
        value.adjust.forEach { adjustment ->
            val adjustmentId = writer.stable(
                StableInvariantPlatformParamAdjustmentsTable,
                StableInvariantPlatformParamAdjustmentsTable.id,
                StableInvariantPlatformParamAdjustmentsTable.createdAt,
            ) {
                it[ipvId] = id
                it[platformParamId] = context.param(component, value.prop, adjustment)
                it[StableInvariantPlatformParamAdjustmentsTable.designSystemId] = designSystemId
            }
            writer.revision(
                InvariantPlatformParamAdjustmentRevisionsTable,
                InvariantPlatformParamAdjustmentRevisionsTable.entityId,
                adjustmentId,
            ) { statement ->
                statement[InvariantPlatformParamAdjustmentRevisionsTable.value] = adjustment.value
                statement[template] = adjustment.template
            }
        }
    }

    private fun insertDependencies(context: SeedContext, parents: Set<String>) {
        seeds.dependencies.filter { it.parent in parents }.forEach { dependency ->
            val parent = context.components.getValue(dependency.parent)
            val child = context.components.getValue(dependency.child)
            val existing = ComponentDependenciesTable.selectAll().where {
                (ComponentDependenciesTable.parentId eq parent) and (ComponentDependenciesTable.childId eq child)
            }.singleOrNull()
            if (existing == null) {
                ComponentDependenciesTable.insertReturning {
                    it[parentId] = parent
                    it[childId] = child
                    it[type] = requireNotNull(RelationTypeDb.fromWire(dependency.type))
                    it[order] = dependency.order
                }.single()
            }
        }
    }

    private val seeds: ComponentSeedPackage by lazy {
        readWebSeed(seedResource) {
            val decoded = Json.decodeFromString<ComponentSeedPackage>(it)
            decoded.validate()
            decoded.copy(components = decoded.components.map(ComponentSeed::withViewAxis))
        }
    }

    private data class SeedContext(
        val components: Map<String, UUID>,
        val properties: Map<PropertyKey, UUID>,
        val tokens: Map<String, UUID>,
        val states: Map<String, UUID>,
        val params: Map<ParamKey, UUID>,
        val enums: Map<PropertyKey, PropertyDefinition>,
        val stateSets: MutableMap<List<UUID>, UUID> =
            mutableMapOf(emptyList<UUID>() to ComponentStateSetsTable.EMPTY_ID),
    ) {
        fun property(component: String, property: String): UUID =
            properties.getValue(PropertyKey(components.getValue(component), property))

        fun propertyOrNull(component: String, property: String): UUID? =
            properties[PropertyKey(components.getValue(component), property)]

        /**
         * Причина пропустить значение сида: свойства нет в базе или значение `enum` нарушает правила
         * [EnumPropertyRules] (не из списка стенда, токен, поправка, состояние); `null` — значение записывается.
         */
        fun skipReason(component: String, value: ValueSeed): String? {
            val key = PropertyKey(components.getValue(component), value.prop)
            if (key !in properties) return "property is not in the database"
            val definition = enums[key] ?: return null
            val stored = StoredPropertyValue(
                value.value.takeIf { value.token == null },
                tokenReference = value.token != null,
                adjustment = value.adjust.takeIf { it.isNotEmpty() }?.let { "adjust" },
                states = value.stateNames().isNotEmpty(),
            )
            return EnumPropertyRules.validateValue(definition, stored)?.let(EnumPropertyRules::message)
        }

        fun param(component: String, property: String, adjustment: AdjustmentSeed): UUID = params.getValue(
            ParamKey(property(component, property), adjustment.platform, adjustment.param),
        )

        fun stateSet(names: List<String>): UUID {
            val ids = names.map(states::getValue).distinct().sorted()
            return stateSets.getOrPut(ids) {
                ComponentStateSetsTable.selectAll().firstOrNull { it[ComponentStateSetsTable.stateIds] == ids }
                    ?.get(ComponentStateSetsTable.id)
                    ?: ComponentStateSetsTable.insertReturning {
                        it[stateIds] = ids
                        it[ownerComponentId] = null
                    }.single()[ComponentStateSetsTable.id]
            }
        }
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger(GeneratedDesignSystemComponentInitializer::class.java)
    }
}

private data class PropertyKey(val componentId: UUID, val name: String)
private data class ParamKey(val propertyId: UUID, val platform: String, val name: String)
private data class StyleKey(val variation: String, val style: String)

@Serializable
private data class ComponentSeedPackage(
    val components: List<ComponentSeed>,
    val dependencies: List<DependencySeed> = emptyList(),
)

private fun ComponentSeedPackage.validate() {
    val names = components.map(ComponentSeed::name).toSet()
    val pairs = dependencies.map { it.parent to it.child }
    pairs.firstDuplicate()?.let { (parent, child) -> invalidWebPackage("Повторяется связь $parent → $child") }
    dependencies.forEach { validateWebSeedDependency(names, it.parent, it.child, it.type) }
    components.forEach { component ->
        component.variations.map(VariationSeed::name).firstDuplicate()?.let { axis ->
            invalidWebPackage("У компонента ${component.name} повторяется ось $axis")
        }
    }
}

private fun <T> List<T>.firstDuplicate(): T? {
    val seen = mutableSetOf<T>()
    return firstOrNull { !seen.add(it) }
}

@Serializable
private data class ComponentSeed(
    val name: String,
    val propertyVariations: List<PropertyVariationSeed> = emptyList(),
    val variations: List<VariationSeed> = emptyList(),
    val appearances: List<AppearanceSeed> = emptyList(),
) {
    /** Все значения шаблона: значения вариаций, инварианты и пересечения. */
    fun values(): List<ValueSeed> = appearances.flatMap { appearance ->
        appearance.values.values.flatMap { byStyle -> byStyle.values.flatten() } +
            appearance.invariants + appearance.combinations
    }
}

/**
 * Шаблон, у каждой конфигурации которого есть вариация `view`: конфигурация без неё получает ось `view` последней
 * со значением `default` по умолчанию. Вариация `view` и её стиль `default` добавляются в шаблон, если их нет.
 */
private fun ComponentSeed.withViewAxis(): ComponentSeed {
    val existing = variations.firstOrNull { it.name.equals(ViewAxis.NAME, ignoreCase = true) }
    val name = existing?.name ?: ViewAxis.NAME
    fun declared(appearance: AppearanceSeed) = appearance.variations ?: variations.map(VariationSeed::name)
    if (appearances.all { appearance -> name in declared(appearance) }) return this
    val view = (existing ?: VariationSeed(name)).let { view ->
        if (view.styles.any { it.name == ViewAxis.DEFAULT_VALUE }) {
            view
        } else {
            view.copy(styles = view.styles + StyleSeed(ViewAxis.DEFAULT_VALUE))
        }
    }
    return copy(
        variations = if (existing == null) variations + view else variations.map { if (it === existing) view else it },
        appearances = appearances.map { appearance ->
            if (name in declared(appearance)) {
                appearance
            } else {
                appearance.copy(
                    variations = declared(appearance) + name,
                    defaults = appearance.defaults + (name to ViewAxis.DEFAULT_VALUE),
                )
            }
        },
    )
}

@Serializable
private data class PropertyVariationSeed(val property: String, val variation: String)

@Serializable
private data class VariationSeed(
    val name: String,
    val description: String? = null,
    val styles: List<StyleSeed> = emptyList(),
)

@Serializable
private data class StyleSeed(val name: String, val description: String? = null)

@Serializable
private data class AppearanceSeed(
    val name: String,
    val variations: List<String>? = null,
    val defaults: Map<String, String> = emptyMap(),
    val values: Map<String, Map<String, List<ValueSeed>>> = emptyMap(),
    val invariants: List<ValueSeed> = emptyList(),
    val combinations: List<ValueSeed> = emptyList(),
)

@Serializable
private data class ValueSeed(
    val prop: String,
    val token: String? = null,
    val value: String? = null,
    val state: kotlinx.serialization.json.JsonElement? = null,
    val adjust: List<AdjustmentSeed> = emptyList(),
    val styles: Map<String, String> = emptyMap(),
) {
    fun stateNames(): List<String> = when (state) {
        null -> emptyList()
        is JsonArray -> state.map { it.jsonPrimitive.content }
        else -> listOf(state.jsonPrimitive.content)
    }
}

/**
 * Позиции значений, как их пишет импорт конфигурации: базовое значение свойства — `0`, значения состояний того же
 * свойства — `1`, `2`, … в порядке сидов. Иначе выгрузка, загруженная обратно, переставляет состояния.
 */
private fun valuePositions(values: List<ValueSeed>): List<Int> {
    val next = mutableMapOf<String, Int>()
    return values.map { value ->
        if (value.stateNames().isEmpty()) 0 else next.merge(value.prop, 1, Int::plus) ?: 1
    }
}

/**
 * Числовое смещение значения из его поправок платформенных параметров по правилу [PlatformParamOffsets.pick]. Оно
 * пишется в колонку `adjustment`, как это делает импорт конфигурации; иначе выгрузка поднимает смещение из поправок,
 * а повторная загрузка переносит его в колонку и меняет значение.
 */
private fun seedOffset(value: ValueSeed): String? {
    val row = UUID(0, 0)
    return PlatformParamOffsets.pick(
        value.adjust.mapNotNull { adjust ->
            adjust.value?.let { PlatformParamOffsets.Candidate(row, value.value ?: value.token, adjust.platform, it) }
        },
    )[row]
}

@Serializable
private data class AdjustmentSeed(
    val platform: String,
    val param: String,
    val value: String? = null,
    val template: String? = null,
)

@Serializable
private data class DependencySeed(
    val parent: String,
    val child: String,
    val type: String,
    val order: Int,
)
