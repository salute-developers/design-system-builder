package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.data.lockDesignSystemMutation
import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.themes.application.palette.TenantPaletteLock
import com.dsbuilder.ds.themes.application.palette.TenantPaletteRepository
import com.dsbuilder.ds.themes.application.palette.TenantPaletteSnapshot
import com.dsbuilder.ds.themes.application.palette.TenantValuePaletteSnapshot
import com.dsbuilder.ds.themes.domain.TenantTokenValue
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import com.dsbuilder.ds.themes.domain.colortokens.ColorTokenFamily
import com.dsbuilder.ds.themes.domain.colortokens.ValuePaletteReferences
import com.dsbuilder.ds.themes.domain.palette.ArchivedTenantPalette
import com.dsbuilder.ds.themes.domain.palette.DefaultPaletteGroups
import com.dsbuilder.ds.themes.domain.palette.PaletteAnchor
import com.dsbuilder.ds.themes.domain.palette.PaletteGroupKind
import com.dsbuilder.ds.themes.domain.palette.PaletteRampRef
import com.dsbuilder.ds.themes.domain.palette.PaletteReference
import com.dsbuilder.ds.themes.domain.palette.PaletteTokenRef
import com.dsbuilder.ds.themes.domain.palette.PaletteTokenValue
import com.dsbuilder.ds.themes.domain.palette.ShadowLayerColors
import com.dsbuilder.ds.themes.domain.palette.StoredPaletteGroup
import com.dsbuilder.ds.themes.domain.palette.StoredPaletteRamp
import com.dsbuilder.ds.themes.domain.palette.SystemPaletteGroup
import com.dsbuilder.ds.themes.domain.palette.TenantPaletteState
import com.dsbuilder.ds.themes.domain.palette.TokenReferenceRewrite
import com.dsbuilder.ds.themes.domain.sizetokens.SizePlatformValues
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Exposed-хранилище палитры темы: таблицы `tenant_palette_*` и значения токенов темы. */
class ExposedTenantPaletteRepository : TenantPaletteRepository {
    override suspend fun initialize(tenantId: UUID) {
        // Идемпотентно: копия шаблона берётся только целиком и один раз, системные группы — только недостающие.
        // `ignore` (ON CONFLICT DO NOTHING) защищает от одновременной инициализации двумя запросами.
        val hasTemplate = !TenantPaletteTemplateTable.selectAll()
            .where { TenantPaletteTemplateTable.tenantId eq tenantId }
            .limit(1)
            .empty()
        // Порядок ключа копии: одновременные инициализации вставляют строки в одном порядке и не блокируют друг друга.
        val templateRows = if (hasTemplate) {
            emptyList()
        } else {
            ThemePaletteTable.selectAll()
                .orderBy(ThemePaletteTable.type to SortOrder.ASC, ThemePaletteTable.shade to SortOrder.ASC)
                .orderBy(ThemePaletteTable.saturation)
                .toList()
        }
        TenantPaletteTemplateTable.batchInsert(templateRows, ignore = true) { row ->
            this[TenantPaletteTemplateTable.tenantId] = tenantId
            this[TenantPaletteTemplateTable.type] = row[ThemePaletteTable.type]
            this[TenantPaletteTemplateTable.shade] = row[ThemePaletteTable.shade]
            this[TenantPaletteTemplateTable.step] = row[ThemePaletteTable.saturation]
            this[TenantPaletteTemplateTable.value] = row[ThemePaletteTable.value]
        }
        val existing = groups(tenantId).mapNotNull { it.systemKey }.toSet()
        SystemPaletteGroup.entries.forEachIndexed { position, group ->
            if (group in existing) return@forEachIndexed
            val owner = requireNotNull(
                currentTenantRows(tenantId = tenantId).singleOrNull(),
            )[TenantsTable.designSystemId]
            insertPaletteGroup(
                owner,
                tenantId,
                StoredPaletteGroup(UUID.randomUUID().toString(), SYSTEM, group, group.label),
                position,
            )
        }
    }

    override suspend fun copy(sourceTenantId: UUID, targetTenantId: UUID) {
        // Шаблон берётся у исходной темы, а не из общей палитры: её шаблон мог быть снят с другой версии общей палитры.
        val sourceTemplate = TenantPaletteTemplateTable.selectAll()
            .where { TenantPaletteTemplateTable.tenantId eq sourceTenantId }
            .orderBy(
                TenantPaletteTemplateTable.type to SortOrder.ASC,
                TenantPaletteTemplateTable.shade to SortOrder.ASC,
            )
            .orderBy(TenantPaletteTemplateTable.step)
            .toList()
        TenantPaletteTemplateTable.batchInsert(sourceTemplate, ignore = true) { row ->
            this[TenantPaletteTemplateTable.tenantId] = targetTenantId
            this[TenantPaletteTemplateTable.type] = row[TenantPaletteTemplateTable.type]
            this[TenantPaletteTemplateTable.shade] = row[TenantPaletteTemplateTable.shade]
            this[TenantPaletteTemplateTable.step] = row[TenantPaletteTemplateTable.step]
            this[TenantPaletteTemplateTable.value] = row[TenantPaletteTemplateTable.value]
        }
        // Недостающие части (шаблон у исходной темы без палитры, системные группы) достраивает обычная инициализация.
        initialize(targetTenantId)
        val before = paletteState(targetTenantId)
        val source = paletteState(sourceTenantId)
        val ids = source.groups.associate { group ->
            group.id to (group.systemKey?.let(before::systemGroupId) ?: UUID.randomUUID().toString())
        }
        val after = before.copy(
            groups = source.groups.map { it.copy(id = ids.getValue(it.id)) },
            ramps = source.ramps.map { it.copy(groupId = ids.getValue(it.groupId)) },
            tokenGroups = source.tokenGroups.mapValues { (_, group) -> ids.getValue(group) },
        )
        save(targetTenantId, before, after)
    }

    override suspend fun initializeFrom(tenantId: UUID, palette: ArchivedTenantPalette, tokenIds: Map<String, UUID>) {
        // Шаблон берётся из архива: общая палитра могла измениться между экспортом и импортом.
        val template = palette.template.entries.sortedBy { it.key.key }
            .flatMap { (ramp, steps) -> steps.entries.sortedBy { it.key }.map { Triple(ramp, it.key, it.value) } }
        TenantPaletteTemplateTable.batchInsert(template, ignore = true) { (ramp, step, value) ->
            this[TenantPaletteTemplateTable.tenantId] = tenantId
            this[TenantPaletteTemplateTable.type] = ramp.type
            this[TenantPaletteTemplateTable.shade] = ramp.shade
            this[TenantPaletteTemplateTable.step] = step
            this[TenantPaletteTemplateTable.value] = value
        }
        initialize(tenantId)
        val before = paletteState(tenantId)
        val groups = palette.groups.map { group ->
            val id = group.systemKey?.let(before::systemGroupId) ?: UUID.randomUUID().toString()
            id to group
        }
        val archived = groups.map { (id, group) -> StoredPaletteGroup(id, group.kind, group.systemKey, group.label) }
        val missing = before.groups.filter { stored -> archived.none { it.id == stored.id } }
        val byLabel = groups.associate { (id, group) -> group.label.lowercase() to id }
        val after = before.copy(
            groups = archived + missing,
            // Системные группы, которых нет в архиве, сохраняют растяжки по умолчанию: иначе их ссылки не раскрылись бы.
            ramps = groups.flatMap { (id, group) ->
                group.ramps.map { StoredPaletteRamp(id, it.slot, it.source, it.added, it.origin, it.anchor, it.steps) }
            } + before.ramps.filter { ramp -> missing.any { it.id == ramp.groupId } },
            tokenGroups = palette.tokenGroups.mapNotNull { (token, label) ->
                val tokenId = tokenIds[token] ?: return@mapNotNull null
                tokenId.toString() to byLabel.getValue(label.lowercase())
            }.toMap(),
        )
        save(tenantId, before, after)
    }

    private fun tokenGroups(tenantId: UUID): Map<String, String> = TenantPaletteTokenGroupsTable.selectAll()
        .where { TenantPaletteTokenGroupsTable.tenantId eq tenantId }
        .associate { row ->
            val tokenId = row[TenantPaletteTokenGroupsTable.tokenId].toString()
            tokenId to row[TenantPaletteTokenGroupsTable.groupId].toString()
        }

    override suspend fun lock(projectId: ProjectId, tenantId: UUID, editRevision: Int): TenantPaletteLock {
        val tenant = currentTenantRows(projectId, tenantId = tenantId).singleOrNull()
            ?.takeIf { it[ThemeDesignSystemsTable.projectId] == projectId.value } ?: return TenantPaletteLock.NotFound
        lockDesignSystemMutation(tenant[TenantsTable.designSystemId])
        return TenantPaletteLock.Locked
    }

    override suspend fun snapshot(
        projectId: ProjectId,
        tenantId: UUID,
        includeSubjectRevisions: Boolean,
    ): TenantPaletteSnapshot? = readSnapshot(projectId, tenantId, includeSubjectRevisions)

    override suspend fun valueSnapshot(
        projectId: ProjectId,
        tenantId: UUID,
        values: List<TenantTokenValue>,
    ): TenantValuePaletteSnapshot? {
        val reusable = values.takeIf { items ->
            items.all { value ->
                val name = value.tokenName
                name != null && value.tokenType != null && DefaultPaletteGroups.stripMode(name) == name
            }
        } ?: return snapshot(projectId, tenantId)?.forValueResolution()
        currentTenantRows(projectId, tenantId = tenantId).singleOrNull() ?: return null
        return TenantValuePaletteSnapshot(
            state = paletteState(tenantId),
            tokens = reusable.paletteTokens(ColorTokenFamily.TYPES),
            values = reusable.paletteIdReferences(),
            layerTokens = reusable.paletteTokens(setOf(ThemeTokenType.SHADOW)),
        )
    }

    private suspend fun readSnapshot(
        projectId: ProjectId,
        tenantId: UUID,
        includeSubjectRevisions: Boolean,
    ): TenantPaletteSnapshot? {
        val tenant = currentTenantRows(projectId, tenantId = tenantId).singleOrNull() ?: return null
        val designSystemId = tenant[TenantsTable.designSystemId]
        val tokens = colorTokens(designSystemId)
        val state = paletteState(tenantId)
        val values = colorValues(designSystemId, tenantId, tokens.map { UUID.fromString(it.id) })
        val shadows = shadowTokens(designSystemId)
        return TenantPaletteSnapshot(
            state,
            tokens,
            values,
            tenant[ThemeDesignSystemsTable.projectId] == projectId.value,
            if (includeSubjectRevisions) paletteSubjectRevisions(tenantId) else emptyMap(),
            layerTokens = shadows,
            layerValues = layerValues(designSystemId, tenantId, shadows.map { UUID.fromString(it.id) }),
        )
    }

    private suspend fun paletteState(tenantId: UUID): TenantPaletteState = TenantPaletteState(
        editRevision = 0,
        template = template(tenantId),
        groups = groups(tenantId),
        ramps = ramps(tenantId),
        tokenGroups = tokenGroups(tenantId),
    )

    private fun List<TenantTokenValue>.paletteTokens(types: Set<ThemeTokenType>): List<PaletteTokenRef> =
        filter { it.tokenType in types && it.tokenId != null }.distinctBy { it.tokenId }.map {
            PaletteTokenRef(requireNotNull(it.tokenId).toString(), requireNotNull(it.tokenName), null)
        }

    private fun List<TenantTokenValue>.paletteIdReferences(): List<PaletteTokenValue> {
        val paletteRows by lazy { paletteRows() }
        return filter { it.tokenType in ColorTokenFamily.TYPES && it.paletteId != null }.mapNotNull { value ->
            val platform = value.platform ?: return@mapNotNull null
            val reference = reference(value.value, value.paletteId, paletteRows) ?: return@mapNotNull null
            PaletteTokenValue(
                requireNotNull(value.tokenId).toString(),
                value.mode,
                platform,
                reference,
                valueId = value.id.toString(),
            )
        }
    }

    override suspend fun save(tenantId: UUID, before: TenantPaletteState, state: TenantPaletteState) {
        val owner = requireNotNull(currentTenantRows(tenantId = tenantId).singleOrNull())[TenantsTable.designSystemId]
        PaletteStateWriter(owner, tenantId).save(before, state)
    }

    override suspend fun rewriteTokenReferences(
        tenantId: UUID,
        rewrite: TokenReferenceRewrite,
        resolveHex: (Int) -> String?,
    ): Int {
        val tokenIds = rewrite.tokenIds.map(UUID::fromString)
        val paletteRows = paletteRows()
        if (tokenIds.isEmpty()) return 0
        val rows = currentThemeTokenValueRows(tenantIds = setOf(tenantId), tokenIds = tokenIds.toSet())
        val shadows = currentThemeTokenRows(tokenIds = tokenIds.toSet())
            .filter { it[ThemeTokenRevisionsTable.type] == ThemeTokenType.SHADOW }
            .mapTo(hashSetOf()) { it[ThemeTokensTable.id] }
        val updates = rows.mapNotNull { row ->
            val payload = if (row[ThemeTokenValuesTable.tokenId] in shadows) {
                rewrittenLayers(row, rewrite, resolveHex)
            } else {
                val whole = reference(row, paletteRows)
                val next = if (whole != null) {
                    rewrite.rewrite(whole, resolveHex)?.let { JsonArray(listOf(JsonPrimitive(it))) }
                } else {
                    // Ссылки в стопах градиента и в слоях iOS и Android: меняются только сами ссылки.
                    row[ThemeTokenValueRevisionsTable.value]?.let { value ->
                        ValuePaletteReferences.rewrite(value) { rewrite.rewrite(it, resolveHex) }.takeIf { it != value }
                    }
                }
                next?.let {
                    ThemeValuePayload(
                        null,
                        it,
                        row[ThemeTokenValueRevisionsTable.overridden],
                        row[ThemeTokenValueRevisionsTable.detached],
                    )
                }
            }
            payload?.let { row[ThemeTokenValuesTable.id] to it }
        }.toMap()
        if (updates.isNotEmpty()) {
            writeThemeValueRevisions(rows.first()[ThemeTokenValuesTable.designSystemId], updates)
        }
        return updates.size
    }

    /**
     * Ссылки цветов слоёв тени на убираемый слот переписываются в каждом слое на своём месте; остальные части слоя и
     * признак своего значения платформы не меняются. `null` — в значении нечего переписывать.
     */
    private fun rewrittenLayers(
        row: ResultRow,
        rewrite: TokenReferenceRewrite,
        resolveHex: (Int) -> String?,
    ): ThemeValuePayload? {
        val value = row[ThemeTokenValueRevisionsTable.value] ?: return null
        // Цвет слоя тени — `#RRGGBBAA`, как его пишет операция токенов размеров.
        val next = ShadowLayerColors.mapReferences(value) { reference ->
            rewrite.rewrite(reference, resolveHex)?.let(SizePlatformValues::normalizedColor)
        }
        if (next == value) return null
        return ThemeValuePayload(
            row[ThemeTokenValueRevisionsTable.paletteId],
            next,
            row[ThemeTokenValueRevisionsTable.overridden],
            row[ThemeTokenValueRevisionsTable.detached],
        )
    }

    /** Тени дизайн-системы: их слои могут ссылаться на ступени палитры. */
    private fun shadowTokens(designSystemId: UUID): List<PaletteTokenRef> = currentThemeTokenRows(designSystemId)
        .filter { it[ThemeTokenRevisionsTable.type] == ThemeTokenType.SHADOW }
        .map { row ->
            val id = row[ThemeTokensTable.id].toString()
            PaletteTokenRef(id, row[ThemeTokenRevisionsTable.name], row[ThemeTokenRevisionsTable.displayName])
        }

    /** Ссылки цветов слоёв теней [tokenIds] темы: по одной на слой со ссылкой. */
    private fun layerValues(designSystemId: UUID, tenantId: UUID, tokenIds: List<UUID>): List<PaletteTokenValue> {
        if (tokenIds.isEmpty()) return emptyList()
        return currentThemeTokenValueRows(
            designSystemId,
            tenantIds = setOf(tenantId),
            tokenIds = tokenIds.toSet(),
            knownTenantIds = setOf(tenantId),
        )
            .flatMap { row ->
                val platform = row[ThemeTokenValuesTable.platform] ?: return@flatMap emptyList()
                ShadowLayerColors.references(row[ThemeTokenValueRevisionsTable.value]).map { reference ->
                    PaletteTokenValue(
                        tokenId = row[ThemeTokenValuesTable.tokenId].toString(),
                        mode = row[ThemeTokenValuesTable.mode]?.wireValue,
                        platform = platform.wireValue,
                        reference = reference,
                        valueId = row[ThemeTokenValuesTable.id].toString(),
                    )
                }
            }
    }

    private fun colorTokens(designSystemId: UUID): List<PaletteTokenRef> = currentThemeTokenRows(designSystemId)
        .filter { it[ThemeTokenRevisionsTable.type] in ColorTokenFamily.TYPES }
        .map { row ->
            val id = row[ThemeTokensTable.id].toString()
            PaletteTokenRef(id, row[ThemeTokenRevisionsTable.name], row[ThemeTokenRevisionsTable.displayName])
        }

    private fun colorValues(
        designSystemId: UUID,
        tenantId: UUID,
        tokenIds: List<UUID>,
    ): List<PaletteTokenValue> {
        val paletteRows by lazy { paletteRows() }
        if (tokenIds.isEmpty()) return emptyList()
        return currentThemeTokenValueRows(
            designSystemId,
            tenantIds = setOf(tenantId),
            tokenIds = tokenIds.toSet(),
            knownTenantIds = setOf(tenantId),
        )
            .flatMap { row ->
                val platform = row[ThemeTokenValuesTable.platform] ?: return@flatMap emptyList()
                // У градиента ссылок может быть несколько: по записи на каждую различную ссылку значения.
                val references = reference(row, paletteRows)?.let(::listOf)
                    ?: ValuePaletteReferences.find(row[ThemeTokenValueRevisionsTable.value]).distinct()
                references.ifEmpty { listOf(null) }.map { reference ->
                    PaletteTokenValue(
                        tokenId = row[ThemeTokenValuesTable.tokenId].toString(),
                        mode = row[ThemeTokenValuesTable.mode]?.wireValue,
                        platform = platform.wireValue,
                        reference = reference,
                        valueId = row[ThemeTokenValuesTable.id].toString(),
                    )
                }
            }
    }

    override suspend fun template(tenantId: UUID): Map<PaletteRampRef, Map<Int, String>> =
        TenantPaletteTemplateTable.selectAll()
            .where { TenantPaletteTemplateTable.tenantId eq tenantId }
            .groupBy(
                { PaletteRampRef(it[TenantPaletteTemplateTable.type], it[TenantPaletteTemplateTable.shade]) },
                { it[TenantPaletteTemplateTable.step] to it[TenantPaletteTemplateTable.value] },
            )
            .mapValues { (_, steps) -> steps.toMap() }

    private fun groups(tenantId: UUID): List<StoredPaletteGroup> = TenantPaletteGroupsTable.selectAll()
        .where { TenantPaletteGroupsTable.tenantId eq tenantId }
        .orderBy(TenantPaletteGroupsTable.position)
        .map { row ->
            StoredPaletteGroup(
                id = row[TenantPaletteGroupsTable.id].toString(),
                kind = row[TenantPaletteGroupsTable.kind],
                systemKey = SystemPaletteGroup.fromWire(row[TenantPaletteGroupsTable.systemKey]),
                label = row[TenantPaletteGroupsTable.label],
            )
        }

    private fun ramps(tenantId: UUID): List<StoredPaletteRamp> {
        val rows = TenantPaletteRampsTable
            .join(
                TenantPaletteGroupsTable,
                JoinType.INNER,
                TenantPaletteRampsTable.groupId,
                TenantPaletteGroupsTable.id,
            )
            .selectAll()
            .where { TenantPaletteGroupsTable.tenantId eq tenantId }
            .orderBy(TenantPaletteRampsTable.createdAt)
            .toList()
        val steps = TenantPaletteStepsTable.selectAll()
            .where { TenantPaletteStepsTable.rampId inList rows.map { it[TenantPaletteRampsTable.id] } }
            .groupBy(
                { it[TenantPaletteStepsTable.rampId] },
                { it[TenantPaletteStepsTable.step] to it[TenantPaletteStepsTable.value] },
            )
        return rows.map { row -> toRamp(row, steps[row[TenantPaletteRampsTable.id]].orEmpty().toMap()) }
    }

    private fun toRamp(row: ResultRow, steps: Map<Int, String>) = StoredPaletteRamp(
        groupId = row[TenantPaletteRampsTable.groupId].toString(),
        slot = PaletteRampRef(row[TenantPaletteRampsTable.slotType], row[TenantPaletteRampsTable.slotShade]),
        source = PaletteRampRef(row[TenantPaletteRampsTable.sourceType], row[TenantPaletteRampsTable.sourceShade]),
        added = row[TenantPaletteRampsTable.added],
        origin = row[TenantPaletteRampsTable.origin],
        anchor = row[TenantPaletteRampsTable.anchorStep]?.let { step ->
            row[TenantPaletteRampsTable.anchorValue]?.let { PaletteAnchor(step, it) }
        },
        steps = steps,
    )

    private fun paletteRows(): Map<UUID, Pair<PaletteRampRef, Int>> = ThemePaletteTable.selectAll().associate { row ->
        val ramp = PaletteRampRef(row[ThemePaletteTable.type], row[ThemePaletteTable.shade])
        row[ThemePaletteTable.id] to (ramp to row[ThemePaletteTable.saturation])
    }

    /** Ссылка значения: `palette_id` с прозрачностью `null`/`["0.56"]` или строка `[type.shade.step][opacity]`. */
    private fun reference(row: ResultRow, paletteRows: Map<UUID, Pair<PaletteRampRef, Int>>): PaletteReference? {
        return reference(
            row[ThemeTokenValueRevisionsTable.value],
            row[ThemeTokenValueRevisionsTable.paletteId],
            paletteRows,
        )
    }

    private fun reference(
        value: JsonElement?,
        paletteId: UUID?,
        paletteRows: Map<
            UUID,
            Pair<
                PaletteRampRef,
                Int,
                >,
            >,
    ): PaletteReference? {
        val text = value.singleText()
        val entry = paletteId?.let(paletteRows::get)
        val opacity = text?.toDoubleOrNull()
        return when {
            entry != null && (value.isEmptyValue() || opacity != null) ->
                PaletteReference(entry.first, entry.second, opacity)
            else -> PaletteReference.parse(text)
        }
    }

    private fun JsonElement?.singleText(): String? = when (this) {
        is JsonArray -> (singleOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
        is JsonPrimitive -> takeIf { it.isString }?.content
        else -> null
    }

    private fun JsonElement?.isEmptyValue(): Boolean =
        this == null || this is JsonNull || (this is JsonArray && isEmpty())

    private companion object {
        val SYSTEM = PaletteGroupKind.SYSTEM
    }
}
