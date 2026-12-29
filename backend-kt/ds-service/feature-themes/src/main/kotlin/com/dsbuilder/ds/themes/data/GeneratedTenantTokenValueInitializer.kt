package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.data.JournalStatisticsRefresh
import com.dsbuilder.ds.core.data.SubjectMutationPaths
import com.dsbuilder.ds.themes.application.ArchivedValueFlags
import com.dsbuilder.ds.themes.application.TenantTokenValueInitializer
import com.dsbuilder.ds.themes.application.TenantValueKey
import com.dsbuilder.ds.themes.domain.ColorConfiguration
import com.dsbuilder.ds.themes.domain.Tenant
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import com.dsbuilder.ds.themes.domain.ThemePaletteType
import com.dsbuilder.ds.themes.domain.ThemeProfile
import com.dsbuilder.ds.themes.domain.ThemeTokenMode
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import com.dsbuilder.ds.themes.domain.colortokens.ColorTokenFamily
import com.dsbuilder.ds.themes.domain.colortokens.ColorValueShape
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.insertReturning
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Записывает эталонные значения токенов из канонического ресурса ds-service. */
internal class GeneratedTenantTokenValueInitializer : TenantTokenValueInitializer {
    override suspend fun initialize(tenant: Tenant, values: List<TenantTokenValueInput>): Boolean =
        initialize(tenant, values, emptyMap())

    override suspend fun initialize(
        tenant: Tenant,
        values: List<TenantTokenValueInput>,
        flags: Map<TenantValueKey, ArchivedValueFlags>,
    ): Boolean {
        // Новая тема добавляет значения всех токенов: после фиксации пересобрать статистику журнала.
        JournalStatisticsRefresh.afterCommit()
        return initialize(tenant.id, tenant.designSystemId, tenant.colorConfiguration, values, flags)
    }

    override suspend fun preparePalette() = ensurePaletteRows()

    override suspend fun initializeTokens(tenantId: UUID, designSystemId: UUID, tokenIds: Set<UUID>) {
        if (tokenIds.isEmpty()) return
        ensurePaletteRows()
        themeDraft(designSystemId) ?: error("Active draft is missing")
        val tenant = currentTenantRows(tenantId = tenantId).singleOrNull() ?: return
        // Профиль темы задаёт значения опорных токенов профиля, как у новой темы с тем же профилем.
        val configuration = ColorConfigurationMapper.fromJson(tenant[TenantRevisionsTable.colorConfig])
        // Те же начальные значения, что получила бы новая тема, но только для новых определений: старые значения
        // темы не перечитываются и не переписываются, в отличие от повторной инициализации темы.
        val values = initialValues(designTokens(designSystemId), paletteIds(), configuration)
            .filterKeys { it.tokenId in tokenIds }
        if (values.isEmpty()) return
        // Как при каноническом создании цветового токена: редакции черновика со всеми путями значения, чтобы ревизия
        // темы выросла, а откат создания токена в журнале убрал и эти значения.
        values.entries.sortedBy { "${it.key.tokenId}:${it.key.platform}:${it.key.mode}" }.forEach { (key, payload) ->
            val entity = UUID.randomUUID()
            ThemeTokenValuesTable.insert {
                it[ThemeTokenValuesTable.id] = entity
                it[ThemeTokenValuesTable.designSystemId] = designSystemId
                it[ThemeTokenValuesTable.tokenId] = key.tokenId
                it[ThemeTokenValuesTable.tenantId] = tenantId
                it[ThemeTokenValuesTable.platform] = key.platform
                it[ThemeTokenValuesTable.mode] = key.mode
                it[ThemeTokenValuesTable.createdAt] = java.time.Instant.now()
            }
            writeThemeValueRevision(
                entity,
                designSystemId,
                payload.paletteId,
                payload.value,
                payload.overridden,
                paths = setOf("/palette_id", "/value", "/overridden", "/detached"),
                detached = payload.detached,
            )
        }
    }

    private fun designTokens(designSystemId: UUID): Map<String, Token> = currentThemeTokenRows(designSystemId)
        .filter { it[ThemeTokensTable.designSystemId] == designSystemId }
        .associate { row ->
            row[ThemeTokenRevisionsTable.name] to Token(row[ThemeTokensTable.id], row[ThemeTokenRevisionsTable.type])
        }

    private fun paletteIds(): Map<PaletteKey, UUID> = ThemePaletteTable.selectAll().associate { row ->
        PaletteKey(row[ThemePaletteTable.type], row[ThemePaletteTable.shade], row[ThemePaletteTable.saturation]) to
            row[ThemePaletteTable.id]
    }

    @Suppress("ReturnCount")
    private fun initialize(
        tenantId: UUID,
        designSystemId: UUID,
        configuration: ColorConfiguration,
        values: List<TenantTokenValueInput>,
        flags: Map<TenantValueKey, ArchivedValueFlags>,
    ): Boolean {
        ensurePaletteRows()
        val draft = themeDraft(designSystemId) ?: error("Active draft is missing")
        val tokens = designTokens(designSystemId)
        val palettes = paletteIds()
        val tokenIds = tokens.values.mapTo(hashSetOf(), Token::id)
        if (values.any { it.tokenId !in tokenIds }) return false
        if (!ThemeTokenValuesTable.selectAll().where { ThemeTokenValuesTable.tenantId eq tenantId }.limit(1).any()) {
            SubjectMutationPaths.withoutBaseComparison {
                insertInitialTenantValues(
                    tenantId,
                    designSystemId,
                    draft[ThemeVersionBoundariesTable.id],
                    draft[ThemeVersionBoundariesTable.sequenceNumber],
                    initialValues(tokens, palettes, configuration) + passedValues(values, flags),
                )
            }
            return true
        }
        check(values.isEmpty()) { "Initial values are accepted only for a theme without values" }
        currentThemeTokenValueRows(designSystemId, tenantIds = setOf(tenantId))
            .forEach { row ->
                saveValue(
                    row,
                    draft,
                    row[ThemeTokenValueRevisionsTable.paletteId],
                    row[ThemeTokenValueRevisionsTable.value],
                    true,
                )
            }
        definitions.forEach { definition ->
            val token = tokens[definition.name]?.takeIf { it.type == definition.type } ?: return@forEach
            val paletteId = definition.palette?.let { key ->
                requireNotNull(palettes[key]) { "Palette $key required by initial token values is missing" }
            }
            saveValue(
                tenantId,
                designSystemId,
                token.id,
                definition.platform,
                definition.mode,
                paletteId,
                definition.value,
                draft,
            )
        }
        insertMissingColorValues(tenantId, designSystemId, tokens, draft)
        overrideProfileAnchors(tenantId, tokens, configuration, draft)
        captureCreationBaselines(tenantId, designSystemId, draft)
        return true
    }

    /** Переданные значения входят в карту до записи и вместе с ней становятся базовыми значениями создания. */
    private fun passedValues(
        values: List<TenantTokenValueInput>,
        flags: Map<TenantValueKey, ArchivedValueFlags>,
    ) = values.associate { value ->
        val flag = flags[TenantValueKey(value.tokenId, value.platform, value.mode)]
        InitialValueKey(value.tokenId, value.platform, value.mode) to InitialValuePayload(
            value.paletteId,
            value.value,
            overridden = flag?.overridden ?: false,
            detached = flag?.detached ?: false,
        )
    }

    private fun initialValues(
        tokens: Map<String, Token>,
        palettes: Map<PaletteKey, UUID>,
        configuration: ColorConfiguration,
    ): Map<InitialValueKey, InitialValuePayload> = buildMap {
        definitions.forEach { definition ->
            val token = tokens[definition.name]?.takeIf { it.type == definition.type } ?: return@forEach
            val paletteId = definition.palette?.let { key ->
                requireNotNull(palettes[key]) { "Required palette is missing" }
            }
            put(
                InitialValueKey(token.id, definition.platform, definition.mode),
                InitialValuePayload(paletteId, definition.value),
            )
        }
        // Несидовые цветовые и градиентные токены получают сплошной цвет: вид значения тема меняет сама.
        tokens.filter { (name, token) ->
            token.type in ColorTokenFamily.TYPES && (name to token.type) !in definitionKeys
        }
            .forEach { (name, token) ->
                ThemeTokenMode.entries.forEach { mode ->
                    ThemeTokenPlatform.entries.forEach { platform ->
                        put(
                            InitialValueKey(token.id, platform, mode),
                            InitialValuePayload(null, colorValueJson(fallbackColorValue(name, mode))),
                        )
                    }
                }
            }
        val names = tokens.entries.associate { it.value.id to it.key }
        entries.toList().forEach { (key, payload) ->
            val name = names[key.tokenId]
            if (name in PROFILE_ANCHORS && key.mode != null) {
                val value = fallbackColorValue(requireNotNull(name), key.mode, configuration)
                put(key, payload.copy(paletteId = null, value = colorValueJson(value)))
            }
        }
    }

    private fun captureCreationBaselines(
        tenantId: UUID,
        designSystemId: UUID,
        draft: org.jetbrains.exposed.v1.core.ResultRow,
    ) {
        currentThemeTokenValueRows(designSystemId, tenantIds = setOf(tenantId)).forEach { row ->
            ThemeTokenValueCreationBaselinesTable.insertIgnore {
                it[designSystemVersionId] = draft[ThemeVersionBoundariesTable.id]
                it[tokenValueId] = row[ThemeTokenValuesTable.id]
                it[ThemeTokenValueCreationBaselinesTable.designSystemId] = designSystemId
                it[paletteId] = row[ThemeTokenValueRevisionsTable.paletteId]
                it[value] = row[ThemeTokenValueRevisionsTable.value]
                it[overridden] = row[ThemeTokenValueRevisionsTable.overridden]
                it[detached] = row[ThemeTokenValueRevisionsTable.detached]
            }
        }
    }

    private fun insertMissingColorValues(
        tenantId: UUID,
        designSystemId: UUID,
        tokens: Map<String, Token>,
        draft: org.jetbrains.exposed.v1.core.ResultRow,
    ) {
        tokens.filter { (_, token) -> token.type in ColorTokenFamily.TYPES }
            .filter { (name, token) -> (name to token.type) !in definitionKeys }
            .forEach { (name, token) ->
                listOf(ThemeTokenMode.LIGHT, ThemeTokenMode.DARK).forEach { mode ->
                    listOf(
                        ThemeTokenPlatform.WEB,
                        ThemeTokenPlatform.IOS,
                        ThemeTokenPlatform.ANDROID,
                    ).forEach { platform ->
                        saveValue(
                            tenantId,
                            designSystemId,
                            token.id,
                            platform,
                            mode,
                            paletteId = null,
                            value = colorValueJson(fallbackColorValue(name, mode)),
                            draft = draft,
                        )
                    }
                }
            }
    }

    private fun overrideProfileAnchors(
        tenantId: UUID,
        tokens: Map<String, Token>,
        configuration: ColorConfiguration,
        draft: org.jetbrains.exposed.v1.core.ResultRow,
    ) {
        val designSystemId = draft[ThemeVersionBoundariesTable.designSystemId]
        val values = currentThemeTokenValueRows(designSystemId, tenantIds = setOf(tenantId))
        PROFILE_ANCHORS.forEach { name ->
            val token = tokens[name] ?: return@forEach
            ThemeTokenMode.entries.forEach { tokenMode ->
                values.filter {
                    it[ThemeTokenValuesTable.tenantId] == tenantId &&
                        it[ThemeTokenValuesTable.tokenId] == token.id &&
                        it[ThemeTokenValuesTable.mode] == tokenMode &&
                        it[ThemeTokenValuesTable.platform] in ThemeTokenPlatform.entries
                }.forEach { row ->
                    saveValue(
                        row,
                        draft,
                        paletteId = null,
                        value = colorValueJson(fallbackColorValue(name, tokenMode, configuration)),
                        deleted = false,
                    )
                }
            }
        }
    }

    private fun saveValue(
        tenantId: UUID,
        designSystemId: UUID,
        tokenId: UUID,
        platform: ThemeTokenPlatform?,
        mode: ThemeTokenMode?,
        paletteId: UUID?,
        value: JsonElement?,
        draft: org.jetbrains.exposed.v1.core.ResultRow,
    ) {
        val entity = ThemeTokenValuesTable.selectAll().where {
            (ThemeTokenValuesTable.tokenId eq tokenId) and
                (ThemeTokenValuesTable.tenantId eq tenantId) and
                (ThemeTokenValuesTable.platform eq platform) and
                (ThemeTokenValuesTable.mode eq mode)
        }.singleOrNull() ?: ThemeTokenValuesTable.insertReturning {
            it[ThemeTokenValuesTable.designSystemId] = designSystemId
            it[ThemeTokenValuesTable.tokenId] = tokenId
            it[ThemeTokenValuesTable.tenantId] = tenantId
            it[ThemeTokenValuesTable.platform] = platform
            it[ThemeTokenValuesTable.mode] = mode
        }.single()
        saveValue(entity, draft, paletteId, value, deleted = false)
    }

    private fun saveValue(
        row: org.jetbrains.exposed.v1.core.ResultRow,
        draft: org.jetbrains.exposed.v1.core.ResultRow,
        paletteId: UUID?,
        value: JsonElement?,
        deleted: Boolean,
    ) {
        // Повторная запись существующего значения сохраняет признаки своего значения платформы и отвязанной подтемы.
        val latest = latestThemeValueRevision(row[ThemeTokenValuesTable.id])
        val overridden = latest?.get(ThemeTokenValueRevisionsTable.overridden) ?: false
        val detached = latest?.get(ThemeTokenValueRevisionsTable.detached) ?: false
        ThemeTokenValueRevisionsTable.deleteWhere {
            (ThemeTokenValueRevisionsTable.tokenValueId eq row[ThemeTokenValuesTable.id]) and
                (ThemeTokenValueRevisionsTable.designSystemVersionId eq draft[ThemeVersionBoundariesTable.id])
        }
        ThemeTokenValueRevisionsTable.insert {
            it[tokenValueId] = row[ThemeTokenValuesTable.id]
            it[designSystemId] = row[ThemeTokenValuesTable.designSystemId]
            it[designSystemVersionId] = draft[ThemeVersionBoundariesTable.id]
            it[versionSequenceNumber] = draft[ThemeVersionBoundariesTable.sequenceNumber]
            it[ThemeTokenValueRevisionsTable.paletteId] = paletteId
            it[ThemeTokenValueRevisionsTable.value] = value
            it[ThemeTokenValueRevisionsTable.overridden] = overridden
            it[ThemeTokenValueRevisionsTable.detached] = detached
            it[ThemeTokenValueRevisionsTable.deleted] = deleted
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun fallbackColorValue(
        name: String,
        mode: ThemeTokenMode,
        configuration: ColorConfiguration = ColorConfiguration(),
    ): String {
        val values = when (configuration.profile) {
            ThemeProfile.SBER -> ProfileValues(
                "#108E26", "#FFFFFF", "#FFFFFF", "#1A9E32", "#101010", "#171717", "#F5F5F5",
            )
            ThemeProfile.MALACHITE -> ProfileValues(
                "#107F8C", "#FFFFFF", "#F7F9F8", "#19B9A5", "#111614", "#162019", "#F2F8F4",
            )
            ThemeProfile.B2B -> ProfileValues(
                "#1B1D22", "#FFFFFF", "#F6F8FC", "#F8FAFC", "#111827", "#172033", "#F3F6FC",
            )
            ThemeProfile.CUSTOM -> configuration.customPalette?.let { palette ->
                ProfileValues(
                    palette.primary, palette.onPrimary, palette.background, palette.primary,
                    "#171717", palette.text, "#F5F5F5",
                )
            }
            null -> defaultProfileValues()
        } ?: defaultProfileValues()
        val normalized = name.lowercase()
        return when {
            normalized.contains("on-accent") ||
                normalized.contains("on_accent") ||
                normalized == "text.on-dark.primary" -> values.onAccent
            normalized.contains("accent") -> if (mode == ThemeTokenMode.LIGHT) values.accentLight else values.accentDark
            normalized.contains("surface") || normalized.contains("background") ->
                if (mode == ThemeTokenMode.LIGHT) values.surfaceLight else values.surfaceDark
            mode == ThemeTokenMode.LIGHT -> values.textLight
            else -> values.textDark
        }.uppercase()
    }

    private fun colorValueJson(value: String): JsonElement =
        Json.parseToJsonElement("[${Json.encodeToString(String.serializer(), value)}]")

    private fun defaultProfileValues() = ProfileValues(
        "#2563EB",
        "#FFFFFF",
        "#F6F8FC",
        "#60A5FA",
        "#111827",
        "#171717",
        "#F5F5F5",
    )

    private val definitions: List<Definition> by lazy {
        val canonical = readDefinitions("token-initial-values.json")
        // В старых ДС тип мог остаться color. Однотонный web-сид сохраняет прежний цвет на всех платформах.
        val colorFallbacks = canonical.filter {
            it.type == ThemeTokenType.GRADIENT && it.platform == ThemeTokenPlatform.WEB &&
                ColorValueShape.solidColor(ThemeTokenPlatform.WEB, it.value) != null
        }.flatMap { web ->
            ThemeTokenPlatform.entries.map { platform -> web.copy(type = ThemeTokenType.COLOR, platform = platform) }
        }
        canonical + colorFallbacks
    }

    private fun readDefinitions(resource: String): List<Definition> {
        val text = requireNotNull(
            javaClass.classLoader.getResourceAsStream("dsbuilder/ds/seeds/$resource"),
        ) {
            "Generated initial token values resource is missing"
        }.bufferedReader().use { it.readText() }
        return Json.parseToJsonElement(text).jsonObject.getValue("values").jsonArray.map { element ->
            val value = element.jsonObject
            val palette = (value["palette"] as? JsonObject)?.let { entry ->
                PaletteKey(
                    requireNotNull(ThemePaletteType.fromWire(entry.getValue("type").jsonPrimitive.content)),
                    entry.getValue("shade").jsonPrimitive.content,
                    entry.getValue("saturation").jsonPrimitive.int,
                )
            }
            Definition(
                name = value.getValue("name").jsonPrimitive.content,
                platform = requireNotNull(
                    ThemeTokenPlatform.fromWire(value.getValue("platform").jsonPrimitive.content),
                ),
                mode = value["mode"]?.jsonPrimitive?.content?.let(ThemeTokenMode::fromWire),
                value = value["value"] ?: Json.parseToJsonElement("null"),
                palette = palette,
                type = ThemeTokenType.fromWire(value.getValue("type").jsonPrimitive.content),
            )
        }
    }

    private val definitionKeys: Set<Pair<String, ThemeTokenType?>> by lazy {
        definitions.mapTo(hashSetOf()) { it.name to it.type }
    }

    private fun ensurePaletteRows() {
        ensureSeedPaletteRows()
    }

    private data class Token(val id: UUID, val type: ThemeTokenType?)
    private data class PaletteKey(val type: ThemePaletteType, val shade: String, val saturation: Int)
    private data class Definition(
        val name: String,
        val platform: ThemeTokenPlatform,
        val mode: ThemeTokenMode?,
        val value: JsonElement,
        val palette: PaletteKey?,
        val type: ThemeTokenType?,
    )
    private data class ProfileValues(
        val accentLight: String,
        val onAccent: String,
        val surfaceLight: String,
        val accentDark: String,
        val surfaceDark: String,
        val textLight: String,
        val textDark: String,
    )

    private companion object {
        val PROFILE_ANCHORS = setOf(
            "surface.default.accent",
            "text.default.accent",
            "text.on-dark.primary",
            "surface.default.solid-card",
            "text.default.primary",
        )
    }
}
