package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.data.SubjectMutationPaths
import com.dsbuilder.ds.core.data.lockDraftSubject
import com.dsbuilder.ds.themes.application.tokengroups.NewTokenGroup
import com.dsbuilder.ds.themes.domain.ThemePaletteType
import com.dsbuilder.ds.themes.domain.ThemeTokenMode
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import com.dsbuilder.ds.themes.domain.tokengroups.TokenGroupKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.insertReturning
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.Instant
import java.util.UUID

/**
 * Токены подсветки кода `syntax.*` из сидов ds-service для дизайн-системы, созданной до их появления
 * (change `syntax-color-tokens`).
 *
 * Пишет в активный черновик текущей транзакции: определения сида, которых у дизайн-системы нет ни в одной редакции
 * (удалённый пользователем токен не возвращается), раздел групп токенов `Syntax`, если группы у дизайн-системы уже
 * есть, и значения сида во всех темах, у которых их нет. Темы, созданные в этом черновике, получают и основы создания
 * новых значений. Опубликованные версии не меняются.
 */
class SyntaxThemeTokens(private val groups: ExposedTokenGroupRepository = ExposedTokenGroupRepository()) {
    /** Дописывает токены и значения; возвращает действующие (не удалённые) токены `syntax.*` по имени. */
    suspend fun ensure(designSystemId: UUID): Map<String, UUID> {
        val draft = themeDraft(designSystemId) ?: return emptyMap()
        val known = ThemeTokenRevisionsTable.selectAll().where {
            (ThemeTokenRevisionsTable.designSystemId eq designSystemId) and
                (ThemeTokenRevisionsTable.name inList definitions.map(Definition::name))
        }.mapTo(hashSetOf()) { it[ThemeTokenRevisionsTable.name] }
        val missing = definitions.filter { it.name !in known }
        if (missing.isNotEmpty()) {
            val placement = placement(designSystemId, missing)
            missing.forEach { definition ->
                val tokenId = UUID.randomUUID()
                ThemeTokensTable.insert {
                    it[id] = tokenId
                    it[ThemeTokensTable.designSystemId] = designSystemId
                    it[createdAt] = Instant.now()
                }
                writeThemeTokenRevision(
                    tokenId,
                    designSystemId,
                    ThemeTokenPayload(
                        definition.name,
                        ThemeTokenType.COLOR,
                        definition.displayName,
                        definition.description,
                        definition.enabled,
                        placement?.groupId,
                        placement?.positions?.get(familyName(definition.name)) ?: 0,
                    ),
                    setOf("/"),
                )
            }
        }
        val tokens = currentThemeTokenRows(designSystemId)
            .filter { it[ThemeTokenRevisionsTable.name] in definitionNames }
            .associate { it[ThemeTokenRevisionsTable.name] to it[ThemeTokensTable.id] }
        writeMissingValues(designSystemId, draft, tokens)
        return tokens
    }

    private class Placement(val groupId: UUID, val positions: Map<String, Int>)

    /**
     * Раздел `Syntax` с подгруппой для новых токенов, если у дизайн-системы уже есть группы цветовых токенов. Без групп
     * токены остаются без группы: их разложит обычная первичная раскладка ([initializeColorTokenGroups]).
     */
    private suspend fun placement(designSystemId: UUID, missing: List<Definition>): Placement? {
        check(lockDraftSubject(designSystemId, "token-group-initialization", designSystemId))
        val existing = groups.list(designSystemId, TokenGroupKind.COLOR)
        if (existing.isEmpty()) return null
        val section = existing.firstOrNull { it.parentId == null && it.code == SYNTAX_GROUP }
            ?: groups.insert(
                NewTokenGroup(
                    designSystemId,
                    TokenGroupKind.COLOR,
                    null,
                    SYNTAX_GROUP,
                    SECTION_LABELS[SYNTAX_SECTION],
                    (existing.filter { it.parentId == null }.maxOfOrNull { it.position } ?: -1) + 1,
                ),
            )
        val child = existing.firstOrNull { it.parentId == section.id }
            ?: groups.insert(NewTokenGroup(designSystemId, TokenGroupKind.COLOR, section.id, null, "Default", 0))
        // Семейства, которые в подгруппе уже есть, сохраняют позицию; новые идут после них по имени, как при раскладке.
        val placed = currentThemeTokenRows(designSystemId)
            .filter { it[ThemeTokenRevisionsTable.groupId] == child.id }
            .associate { familyName(it[ThemeTokenRevisionsTable.name]) to it[ThemeTokenRevisionsTable.position] }
        val next = (placed.values.maxOrNull() ?: -1) + 1
        val added = missing.map { familyName(it.name) }.distinct().filter { it !in placed }.sorted()
        return Placement(child.id, placed + added.withIndex().associate { (index, family) -> family to next + index })
    }

    private fun writeMissingValues(
        designSystemId: UUID,
        draft: org.jetbrains.exposed.v1.core.ResultRow,
        tokens: Map<String, UUID>,
    ) {
        if (tokens.isEmpty()) return
        val draftId = draft[ThemeVersionBoundariesTable.id]
        // Значения сида со ссылкой на палитру пишутся как `palette_id`, как у новой темы.
        val palettes = ensureSeedPaletteRows()
        currentTenantRows(designSystemId = designSystemId).map { it[TenantsTable.id] }.distinct().forEach { tenantId ->
            val present = ThemeTokenValuesTable.selectAll().where {
                (ThemeTokenValuesTable.tenantId eq tenantId) and (ThemeTokenValuesTable.tokenId inList tokens.values)
            }.mapTo(hashSetOf()) {
                ValueKey(
                    it[ThemeTokenValuesTable.tokenId],
                    it[ThemeTokenValuesTable.platform],
                    it[ThemeTokenValuesTable.mode],
                )
            }
            val createdInDraft = createdInDraft(tenantId, draftId)
            values.forEach { value ->
                val tokenId = tokens[value.name] ?: return@forEach
                if (ValueKey(tokenId, value.platform, value.mode) in present) return@forEach
                val entity = ThemeTokenValuesTable.insertReturning {
                    it[ThemeTokenValuesTable.designSystemId] = designSystemId
                    it[ThemeTokenValuesTable.tokenId] = tokenId
                    it[ThemeTokenValuesTable.tenantId] = tenantId
                    it[platform] = value.platform
                    it[mode] = value.mode
                }.single()[ThemeTokenValuesTable.id]
                val paletteId = value.palette?.let { key ->
                    requireNotNull(palettes[key]) { "Palette $key required by syntax token values is missing" }
                }
                writeThemeValueRevision(
                    entity,
                    designSystemId,
                    paletteId,
                    value.value,
                    overridden = false,
                    paths = setOf("/"),
                )
                if (createdInDraft) captureCreationBaseline(designSystemId, draftId, entity, paletteId, value.value)
            }
        }
    }

    /** Тема создана в этом черновике: журнал сравнивает её значения с основами создания, а не с публикацией. */
    private fun createdInDraft(tenantId: UUID, draftId: UUID): Boolean = ThemeTokenValueCreationBaselinesTable
        .join(
            ThemeTokenValuesTable,
            org.jetbrains.exposed.v1.core.JoinType.INNER,
            ThemeTokenValueCreationBaselinesTable.tokenValueId,
            ThemeTokenValuesTable.id,
        )
        .selectAll()
        .where {
            (ThemeTokenValueCreationBaselinesTable.designSystemVersionId eq draftId) and
                (ThemeTokenValuesTable.tenantId eq tenantId)
        }
        .limit(1)
        .any()

    private fun captureCreationBaseline(
        designSystemId: UUID,
        draftId: UUID,
        entity: UUID,
        paletteId: UUID?,
        value: JsonElement,
    ) {
        SubjectMutationPaths.withoutBaseComparison {
            ThemeTokenValueCreationBaselinesTable.insertIgnore {
                it[designSystemVersionId] = draftId
                it[tokenValueId] = entity
                it[ThemeTokenValueCreationBaselinesTable.designSystemId] = designSystemId
                it[ThemeTokenValueCreationBaselinesTable.paletteId] = paletteId
                it[ThemeTokenValueCreationBaselinesTable.value] = value
                it[overridden] = false
                it[detached] = false
            }
        }
    }

    private data class ValueKey(val tokenId: UUID, val platform: ThemeTokenPlatform?, val mode: ThemeTokenMode?)

    private data class Definition(
        val name: String,
        val displayName: String,
        val description: String,
        val enabled: Boolean,
    )

    private data class Value(
        val name: String,
        val platform: ThemeTokenPlatform,
        val mode: ThemeTokenMode?,
        /** Литерал сида или JSON `null`, если значение — ссылка на палитру. */
        val value: JsonElement,
        val palette: SeedPaletteKey?,
    )

    private val definitions: List<Definition> by lazy {
        Json.parseToJsonElement(resource("dsbuilder/ds/seeds/token-definitions.json")).jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("name").jsonPrimitive.content.startsWith(PREFIX) }
            .map {
                Definition(
                    it.getValue("name").jsonPrimitive.content,
                    it.getValue("displayName").jsonPrimitive.content,
                    it.getValue("description").jsonPrimitive.content,
                    it.getValue("enabled").jsonPrimitive.content.toBoolean(),
                )
            }
            .distinctBy(Definition::name)
    }

    private val definitionNames: Set<String> by lazy { definitions.mapTo(hashSetOf(), Definition::name) }

    private val values: List<Value> by lazy {
        Json.parseToJsonElement(resource("dsbuilder/ds/seeds/token-initial-values.json")).jsonObject
            .getValue("values").jsonArray
            .map { it.jsonObject }
            .filter { it.getValue("name").jsonPrimitive.content.startsWith(PREFIX) }
            .map {
                Value(
                    it.getValue("name").jsonPrimitive.content,
                    requireNotNull(ThemeTokenPlatform.fromWire(it.getValue("platform").jsonPrimitive.content)),
                    it["mode"]?.jsonPrimitive?.content?.let(ThemeTokenMode::fromWire),
                    it.getValue("value"),
                    (it["palette"] as? kotlinx.serialization.json.JsonObject)?.let { palette ->
                        SeedPaletteKey(
                            requireNotNull(ThemePaletteType.fromWire(palette.getValue("type").jsonPrimitive.content)),
                            palette.getValue("shade").jsonPrimitive.content,
                            palette.getValue("saturation").jsonPrimitive.content.toInt(),
                        )
                    },
                )
            }
    }

    private fun resource(path: String): String = requireNotNull(javaClass.classLoader.getResourceAsStream(path)) {
        "Seed resource $path is missing"
    }.bufferedReader().use { it.readText() }

    private companion object {
        const val PREFIX = "syntax."
        const val SYNTAX_SECTION = 7

        /** Семейство токена: имя без группы и суффикса состояния (`syntax.on-dark.sky-blue-hover` → `sky-blue`). */
        fun familyName(name: String): String =
            name.substringAfterLast('.').removeSuffix("-hover").removeSuffix("-active")
    }
}
