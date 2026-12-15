package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ApiMetaRepository
import com.dsbuilder.ds.components.application.CoreMetaValidation
import com.dsbuilder.ds.components.application.ImportApiMeta
import com.dsbuilder.ds.components.domain.AliasDeprecation
import com.dsbuilder.ds.components.domain.ApiMetaAlias
import com.dsbuilder.ds.components.domain.ApiMetaImportReport
import com.dsbuilder.ds.components.domain.EnumPropertyRules
import com.dsbuilder.ds.components.domain.PropertyStateSupport
import com.dsbuilder.ds.components.domain.StateNames
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID

/**
 * Атомарный релизный импорт: стабильный каталог пополняется, выбранный состав хранится в проекции.
 * Тип существующего ключа не переписывается. Неизвестный нормализованный тип отклоняет весь запрос.
 */
internal class ExposedApiMetaRepository : ApiMetaRepository {
    override suspend fun import(command: ImportApiMeta): ApiMetaRepository.ImportAttempt {
        val error = CoreMetaValidation.error(command, PropertyTypeDb.entries.mapTo(hashSetOf()) { it.wireValue })
        if (error != null) return ApiMetaRepository.ImportAttempt.Failed(error)
        val releases = ExposedCoreReleaseImport()
        releases.lock(command.platform)
        if (!command.existingReleaseOnly && !releases.libraryMatches(command)) {
            return ApiMetaRepository.ImportAttempt.Conflict("CORE_LIBRARY_CONFLICT")
        }
        val projection = coreMetaProjection(command)
        val existing = releases.existing(command, projection)
        return if (existing != null) {
            if (existing.matches) {
                ApiMetaRepository.ImportAttempt.Success(ApiMetaImportReport(releaseId = existing.id.toString()))
            } else {
                ApiMetaRepository.ImportAttempt.Conflict("CORE_RELEASE_IMMUTABLE")
            }
        } else if (command.existingReleaseOnly) {
            ApiMetaRepository.ImportAttempt.RegistrationForbidden
        } else {
            val report = importMeta(command)
            val releaseId = releases.insert(command, projection)
            ApiMetaRepository.ImportAttempt.Success(report.copy(releaseId = releaseId.toString()))
        }
    }

    private fun importMeta(command: ImportApiMeta): ApiMetaImportReport {
        val platform = requireNotNull(ComponentPlatformDb.fromWire(command.platform))
        val counters = Counters()
        val components = merge(command.components, counters.rejected)
        val names = components.map(MergedComponent::name)
        val componentIds = ensureComponents(platform, names, counters)
        val ids = componentIds.values.toList()
        val preview = command.pullRequestNumber != null
        ensureCommonStates(command.interactionStates.orEmpty(), counters, preview)
        ensureStates(components, componentIds, counters)
        val properties = ensureProperties(components, componentIds, ids, counters)
        ensureAliases(platform, properties.aliasRows, counters, preview)
        val previewCommon = command.interactionStates.orEmpty().takeIf { preview }
        applyStateSupport(components, componentIds, properties, counters, previewCommon)
        return counters.toReport(absent(platform, components, componentIds, properties.existing))
    }

    private fun ensureComponents(
        platform: ComponentPlatformDb,
        names: List<String>,
        counters: Counters,
    ): Map<String, UUID> {
        fun load(part: List<String>) = ComponentsTable.selectAll()
            .where { (ComponentsTable.platform eq platform) and (ComponentsTable.name inList part) }
            .associate { it[ComponentsTable.name] to it[ComponentsTable.id] }

        val ids = linkedMapOf<String, UUID>()
        names.chunked(CHUNK_SIZE).forEach { ids += load(it) }
        names.filter { it !in ids }.forEach { name ->
            val inserted = ComponentsTable.insertIgnore {
                it[ComponentsTable.name] = name
                it[ComponentsTable.platform] = platform
                it[description] = COMPONENT_DESCRIPTION
            }
            counters.createdComponents += inserted.insertedCount
        }
        // A row created concurrently between the read and the insert is ignored by the insert: read it back.
        names.filter { it !in ids }.chunked(CHUNK_SIZE).forEach { ids += load(it) }
        return ids
    }

    /** Регистрирует новые общие состояния или открывает PR-состояние для обычных релизов. */
    private fun ensureCommonStates(names: List<String>, counters: Counters, preview: Boolean) {
        if (names.isEmpty()) return
        val states = StableComponentStatesTable
        val known = states.selectAll().where { states.componentId.isNull() }
            .groupBy { StateNames.canonical(it[states.name]) }
        val opened = names.distinctBy(StateNames::canonical).mapNotNull { name ->
            val matches = known[StateNames.canonical(name)].orEmpty()
            when {
                matches.isEmpty() -> {
                    val inserted = states.insertIgnore {
                        it[componentId] = null
                        it[states.name] = name
                        it[previewOnly] = preview
                    }.insertedCount
                    counters.createdStates += inserted
                    name.takeIf { inserted > 0 }
                }
                !preview && matches.all { it[states.previewOnly] } -> {
                    states.update({ states.id inList matches.map { it[states.id] } }) { it[previewOnly] = false }
                    matches.first()[states.name]
                }
                else -> null
            }
        }
        if (!preview) PropertyStateSupportStore.moveSupportOffShadows(opened)
    }

    /**
     * Записывает признак поддержки состояний свойств манифеста. Имена разрешаются по общему правилу
     * [StateNames.resolve]; неразрешённые попадают в отчёт и в список не входят. У существующего свойства признак
     * меняется только при отличии флага или множества состояний.
     */
    private fun applyStateSupport(
        components: List<MergedComponent>,
        componentIds: Map<String, UUID>,
        properties: Properties,
        counters: Counters,
        previewCommon: List<String>?,
    ) {
        val scopeIds = componentIds.values.toList()
        val index = stateIndex(components, componentIds, previewCommon)
        val after = existingProperties(scopeIds)
        val current = if (previewCommon == null) {
            PropertyStateSupportStore.load(after.values.map(StoredProperty::id))
        } else {
            emptyMap()
        }
        val changed = LinkedHashMap<UUID, PropertyStateSupport>()
        components.forEach { component ->
            val componentId = componentIds.getValue(component.name)
            component.properties.forEach property@{ property ->
                val support = property.stateSupport ?: return@property
                // Отклонённого свойства (неизвестный тип) в базе нет.
                val stored = after[componentId to property.name] ?: return@property
                val resolved = support.states.map { name -> name to index.resolve(name, componentId) }
                resolved.filter { it.second == null }.forEach { (name, _) ->
                    counters.unresolvedStates += "${component.name}.${property.name}: $name"
                }
                if (previewCommon != null) return@property
                val stateIds = resolved.mapNotNull { it.second }.distinct()
                val wanted = PropertyStateSupport(stateIds, support.combinations)
                if (current[stored.id]?.sameAs(wanted) == true) return@property
                changed[stored.id] = wanted
                if (properties.existing.containsKey(componentId to property.name)) counters.stateSupportChanged++
            }
        }
        PropertyStateSupportStore.replace(changed)
    }

    private fun stateIndex(
        components: List<MergedComponent>,
        componentIds: Map<String, UUID>,
        previewCommon: List<String>?,
    ): StateIndex {
        val states = if (previewCommon == null) ComponentStatesTable else StableComponentStatesTable
        val declared = previewCommon.orEmpty().mapTo(hashSetOf(), StateNames::canonical)
        val own = components.associate { componentIds.getValue(it.name) to it.states.toSet() }
        return StateIndex(
            states.selectAll().where { states.componentId.isNull() or (states.componentId inList componentIds.values) }
                .orderBy(states.createdAt to SortOrder.ASC, states.id to SortOrder.ASC)
                .mapNotNull { row ->
                    val owner = row[states.componentId]
                    val name = row[states.name]
                    val available = when {
                        previewCommon == null -> true
                        owner == null -> !row[states.previewOnly] || StateNames.canonical(name) in declared
                        else -> name in own[owner].orEmpty()
                    }
                    if (!available) return@mapNotNull null
                    PropertyStateSupportStore.ScopedState(row[states.id], StateNames.Scoped(owner, name))
                },
        )
    }

    private fun ensureStates(
        components: List<MergedComponent>,
        componentIds: Map<String, UUID>,
        counters: Counters,
    ) {
        val existing = hashSetOf<Pair<UUID, String>>()
        componentIds.values.toList().chunked(CHUNK_SIZE).forEach { part ->
            ComponentStatesTable.selectAll().where { ComponentStatesTable.componentId inList part }
                .forEach { row ->
                    existing += requireNotNull(row[ComponentStatesTable.componentId]) to row[ComponentStatesTable.name]
                }
        }
        components.forEach { component ->
            val componentId = componentIds[component.name] ?: return@forEach
            component.states.filter { (componentId to it) !in existing }.forEach { state ->
                counters.createdStates += ComponentStatesTable.insertIgnore {
                    it[ComponentStatesTable.componentId] = componentId
                    it[name] = state
                }.insertedCount
            }
        }
    }

    private fun existingProperties(ids: List<UUID>): Map<Pair<UUID, String>, StoredProperty> {
        val result = linkedMapOf<Pair<UUID, String>, StoredProperty>()
        ids.chunked(CHUNK_SIZE).forEach { part ->
            PropertiesTable.selectAll().where { PropertiesTable.componentId inList part }.forEach { row ->
                val componentId = row[PropertiesTable.componentId] ?: return@forEach
                result[componentId to row[PropertiesTable.name]] =
                    StoredProperty(row[PropertiesTable.id], row[PropertiesTable.type].wireValue, componentId)
            }
        }
        return result
    }

    private fun ensureProperties(
        components: List<MergedComponent>,
        componentIds: Map<String, UUID>,
        ids: List<UUID>,
        counters: Counters,
    ): Properties {
        val existing = existingProperties(ids)
        val supported = PropertyTypeDb.entries.mapTo(hashSetOf()) { it.wireValue }
        val candidates = mutableListOf<AliasCandidate>()
        components.forEach { component ->
            val componentId = componentIds[component.name] ?: return@forEach
            component.properties.forEach { property ->
                val stored = existing[componentId to property.name]
                val candidate = AliasCandidate(componentId, property.name, property.aliases)
                if (writeProperty(component.name, componentId, property, stored, supported, counters)) {
                    candidates += candidate
                }
            }
        }
        val after = existingProperties(ids)
        return Properties(existing, candidates.flatMap { it.resolve(after) })
    }

    /** Writes one property; returns false when it was rejected and so has no platform names to write. */
    private fun writeProperty(
        componentName: String,
        componentId: UUID,
        property: ImportApiMeta.Property,
        stored: StoredProperty?,
        supported: Set<String>,
        counters: Counters,
    ): Boolean {
        when {
            stored != null && stored.type == property.type -> counters.unchangedProperties++
            stored != null ->
                counters.typeMismatches +=
                    "$componentName.${property.name}: db=${stored.type}, meta=${property.type}"
            property.type !in supported -> {
                counters.rejected += ApiMetaImportReport.Rejection(
                    componentName,
                    property.name,
                    "unknown property type: ${property.type}",
                )
                return false
            }
            else -> counters.createdProperties += PropertiesTable.insertIgnore {
                it[PropertiesTable.componentId] = componentId
                it[name] = property.name
                it[type] = requireNotNull(PropertyTypeDb.fromWire(property.type))
                it[description] = property.description?.takeIf(String::isNotEmpty)
                // Список `enum` в каталоге — снимок первого импорта; действующий список хранит релиз Core.
                if (property.type == EnumPropertyRules.TYPE) {
                    it[enumValues] = property.values
                    it[defaultValue] = property.defaultValue
                }
            }.insertedCount
        }
        return true
    }

    private fun ensureAliases(
        platform: ComponentPlatformDb,
        rows: List<AliasRow>,
        counters: Counters,
        preview: Boolean,
    ) {
        val stored = hashMapOf<Pair<UUID, String>, StoredAlias>()
        rows.map(AliasRow::propertyId).distinct().chunked(CHUNK_SIZE).forEach { part ->
            PropertyPlatformParamsTable.selectAll().where {
                (PropertyPlatformParamsTable.platform eq platform) and
                    (PropertyPlatformParamsTable.propertyId inList part)
            }.forEach { row ->
                val key = row[PropertyPlatformParamsTable.propertyId] to row[PropertyPlatformParamsTable.name]
                stored[key] = StoredAlias(
                    row[PropertyPlatformParamsTable.id],
                    row[PropertyPlatformParamsTable.deprecated],
                    row[PropertyPlatformParamsTable.deprecatedMessage],
                )
            }
        }
        rows.forEach { row ->
            val known = stored[row.propertyId to row.name]
            if (!preview) {
                applyAlias(platform, row, known, counters)
            } else if (known == null) {
                applyAlias(
                    platform,
                    AliasRow(row.propertyId, row.name, AliasDeprecation.Unknown),
                    null,
                    counters,
                )
            }
        }
    }

    private fun applyAlias(platform: ComponentPlatformDb, row: AliasRow, known: StoredAlias?, counters: Counters) {
        val deprecation = row.deprecation
        if (known == null) {
            val deprecated = deprecation is AliasDeprecation.Deprecated
            val inserted = PropertyPlatformParamsTable.insertIgnore {
                it[propertyId] = row.propertyId
                it[PropertyPlatformParamsTable.platform] = platform
                it[name] = row.name
                it[PropertyPlatformParamsTable.deprecated] = deprecated
                it[deprecatedMessage] = (deprecation as? AliasDeprecation.Deprecated)?.message
            }.insertedCount
            counters.createdAliases += inserted
            if (deprecated) counters.deprecatedMarked += inserted
            return
        }
        // Existing name: only the deprecation status changes.
        when {
            deprecation is AliasDeprecation.Deprecated -> {
                when {
                    !known.deprecated -> counters.deprecatedMarked++
                    known.message != deprecation.message -> counters.deprecatedMessageChanged++
                    else -> return
                }
                setDeprecation(known.id, true, deprecation.message)
            }
            deprecation is AliasDeprecation.Current && known.deprecated -> {
                counters.deprecatedCleared++
                setDeprecation(known.id, false, null)
            }
        }
    }

    private fun setDeprecation(id: UUID, deprecated: Boolean, message: String?) {
        StablePropertyPlatformParamsTable.update({ StablePropertyPlatformParamsTable.id eq id }) {
            it[StablePropertyPlatformParamsTable.deprecated] = deprecated
            it[deprecatedMessage] = message
        }
    }

    /** For information only: stored for the platform but absent from the meta. */
    private fun absent(
        platform: ComponentPlatformDb,
        components: List<MergedComponent>,
        componentIds: Map<String, UUID>,
        stored: Map<Pair<UUID, String>, StoredProperty>,
    ): List<String> {
        val inMeta = components.mapTo(hashSetOf(), MergedComponent::name)
        val result = ComponentsTable.selectAll().where { ComponentsTable.platform eq platform }
            .map { it[ComponentsTable.name] }.filter { it !in inMeta }.toMutableList()
        val nameById = componentIds.entries.associate { it.value to it.key }
        val manifestProperties = components.flatMapTo(hashSetOf()) { c -> c.properties.map { "${c.name}.${it.name}" } }
        stored.forEach { (key, _) ->
            val componentName = nameById[key.first] ?: return@forEach
            if ("$componentName.${key.second}" !in manifestProperties) result += "$componentName.${key.second}"
        }
        return result.sorted()
    }

    /**
     * Collapses repeats of one component and one property.
     *
     * The first occurrence wins, a repeat with a contradicting type is rejected, and the platform
     * names of a repeat with the same type are added to those of the first occurrence.
     */
    private fun merge(
        components: List<ImportApiMeta.Component>,
        rejected: MutableList<ApiMetaImportReport.Rejection>,
    ): List<MergedComponent> {
        val properties = linkedMapOf<String, MutableList<ImportApiMeta.Property>>()
        val states = linkedMapOf<String, MutableList<String>>()
        components.forEach { component ->
            properties.getOrPut(component.name, ::mutableListOf) += component.properties
            states.getOrPut(component.name, ::mutableListOf) += component.states
        }
        return properties.map { (name, source) ->
            val merged = linkedMapOf<String, ImportApiMeta.Property>()
            source.forEach { property ->
                val known = merged[property.name]
                when {
                    known == null -> merged[property.name] = property
                    known.type != property.type -> rejected += ApiMetaImportReport.Rejection(
                        name,
                        property.name,
                        "duplicate property with a different type: ${known.type} and ${property.type}",
                    )
                    else -> merged[property.name] = known.copy(
                        aliases = ApiMetaAlias.merge(known.aliases + property.aliases),
                        stateSupport = mergeSupport(known.stateSupport, property.stateSupport),
                    )
                }
            }
            MergedComponent(name, merged.values.toList(), states.getValue(name).distinct())
        }
    }

    /** Индекс состояний по каноническому имени: то же правило, что [StateNames.resolve], без прохода по списку. */
    private class StateIndex(states: List<PropertyStateSupportStore.ScopedState>) {
        private val common = HashMap<String, UUID>()
        private val own = HashMap<Pair<UUID, String>, UUID>()

        init {
            states.forEach { state ->
                val key = StateNames.canonical(state.scope.name)
                val owner = state.scope.componentId
                if (owner == null) common.putIfAbsent(key, state.id) else own.putIfAbsent(owner to key, state.id)
            }
        }

        fun resolve(name: String, componentId: UUID): UUID? =
            StateNames.canonical(name).let { key -> common[key] ?: own[componentId to key] }
    }

    private fun PropertyStateSupport.sameAs(other: PropertyStateSupport) =
        combinations == other.combinations && stateIds.toSet() == other.stateIds.toSet()

    /** Сводит признак повторов свойства: списки объединяются, сочетания — только если их допускают все. */
    private fun mergeSupport(
        first: ImportApiMeta.StateSupport?,
        second: ImportApiMeta.StateSupport?,
    ): ImportApiMeta.StateSupport? = if (first == null || second == null) {
        first ?: second
    } else {
        ImportApiMeta.StateSupport(
            (first.states + second.states).distinctBy(StateNames::canonical),
            first.combinations && second.combinations,
        )
    }

    private class MergedComponent(
        val name: String,
        val properties: List<ImportApiMeta.Property>,
        val states: List<String>,
    )

    private class StoredProperty(val id: UUID, val type: String, val componentId: UUID)

    private class StoredAlias(val id: UUID, val deprecated: Boolean, val message: String?)

    private class AliasCandidate(val componentId: UUID, val propertyName: String, val aliases: List<ApiMetaAlias>) {
        fun resolve(properties: Map<Pair<UUID, String>, StoredProperty>): List<AliasRow> =
            properties[componentId to propertyName]?.let { stored ->
                aliases.map { AliasRow(stored.id, it.name, it.deprecation) }
            }.orEmpty()
    }

    private class AliasRow(val propertyId: UUID, val name: String, val deprecation: AliasDeprecation)

    private class Properties(
        val existing: Map<Pair<UUID, String>, StoredProperty>,
        val aliasRows: List<AliasRow>,
    )

    private class Counters {
        var createdComponents = 0
        var createdProperties = 0
        var createdStates = 0
        var createdAliases = 0
        var unchangedProperties = 0
        var deprecatedMarked = 0
        var deprecatedMessageChanged = 0
        var deprecatedCleared = 0
        var stateSupportChanged = 0
        val unresolvedStates = mutableListOf<String>()
        val rejected = mutableListOf<ApiMetaImportReport.Rejection>()
        val typeMismatches = mutableListOf<String>()

        fun toReport(absent: List<String>) = ApiMetaImportReport(
            createdComponents,
            createdProperties,
            createdStates,
            createdAliases,
            unchangedProperties,
            deprecatedMarked,
            deprecatedMessageChanged,
            deprecatedCleared,
            stateSupportChanged,
            rejected.toList(),
            typeMismatches.toList(),
            absent,
            unresolvedStates.toList(),
        )
    }

    private companion object {
        const val CHUNK_SIZE = 1000
        const val COMPONENT_DESCRIPTION = "Imported from api-meta"
    }
}
