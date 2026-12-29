package com.dsbuilder.ds.app

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.application.DsRequestContext
import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TransactionRunner
import com.dsbuilder.ds.core.domain.TokenValueShape
import com.dsbuilder.ds.designsystems.application.ExportedDefinition
import com.dsbuilder.ds.designsystems.application.ExportedTenant
import com.dsbuilder.ds.designsystems.application.ExportedThemeReader
import com.dsbuilder.ds.designsystems.application.ExportedValue
import com.dsbuilder.ds.designsystems.application.notExportable
import com.dsbuilder.ds.themes.application.GetTenantTokenValuesUseCase
import com.dsbuilder.ds.themes.application.TenantRepository
import com.dsbuilder.ds.themes.application.palette.TenantPaletteRepository
import com.dsbuilder.ds.themes.domain.TenantTokenValue
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import com.dsbuilder.ds.themes.domain.colortokens.ColorTokenFamily
import com.dsbuilder.ds.themes.domain.colortokens.ColorValueShape
import com.dsbuilder.ds.themes.domain.colortokens.ValuePaletteReferences
import com.dsbuilder.ds.themes.domain.palette.ArchivedPaletteCodec
import com.dsbuilder.ds.themes.domain.palette.ShadowLayerColors
import com.dsbuilder.ds.themes.presentation.ColorConfigurationDto
import com.dsbuilder.ds.tokens.application.PaletteRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.util.UUID

/**
 * Темы для экспорта через модуль тем: файлы значений в форме `theme fetch` из опубликованной формы
 * `GET token-values`, хранимая форма — когда импорт файла дал бы другое значение. Записей нет.
 */
internal class RuntimeExportedThemeReader(
    private val values: GetTenantTokenValuesUseCase,
    private val tenants: TenantRepository,
    private val palettes: TenantPaletteRepository,
    private val catalog: PaletteRepository,
    private val transactions: TransactionRunner,
) : ExportedThemeReader {
    override suspend fun read(
        context: DsRequestContext,
        designSystemId: UUID,
        tenantIds: List<UUID>,
        definitions: Map<UUID, ExportedDefinition>,
    ): DsResult<List<ExportedTenant>> = DsResult.Success(
        tenantIds.map { tenantId ->
            when (val tenant = tenant(context, tenantId, definitions)) {
                is DsResult.Failure -> return tenant
                is DsResult.Success -> tenant.value
            }
        },
    )

    override suspend fun palette(context: DsRequestContext): JsonObject {
        val entries = (transactions.readOnly { DsResult.Success(catalog.list()) } as DsResult.Success).value
        // Та же форма, что `theme fetch` пишет в `.sdds/tenants/palette.json`: оттенок → ступень → HEX.
        return JsonObject(
            entries.groupBy { it.shade }.toSortedMap().mapValues { (_, items) ->
                JsonObject(
                    items.sortedBy { it.saturation }
                        .associate { it.saturation.toString() to JsonPrimitive(it.value) },
                )
            },
        )
    }

    @Suppress("ReturnCount")
    private suspend fun tenant(
        context: DsRequestContext,
        tenantId: UUID,
        definitions: Map<UUID, ExportedDefinition>,
    ): DsResult<ExportedTenant> {
        val loaded = transactions.readOnly {
            val tenant = tenants.findAccessible(context.projectId, tenantId)
            val snapshot = tenant?.let { palettes.snapshot(context.projectId, tenantId) }
            if (tenant == null) DsResult.Failure(DsFailure.NotFound) else DsResult.Success(tenant to snapshot)
        }
        val (tenant, snapshot) = when (loaded) {
            is DsResult.Failure -> return loaded
            is DsResult.Success -> loaded.value
        }
        val published = when (val read = values.execute(context, tenantId)) {
            is DsResult.Failure -> return read
            is DsResult.Success -> read.value
        }
        val exported = published.mapNotNull { value ->
            val definition = value.tokenId?.let(definitions::get) ?: return@mapNotNull null
            when (val item = exported(value, definition)) {
                is DsResult.Failure -> return item
                is DsResult.Success -> item.value
            }
        }
        val state = snapshot?.state?.takeIf { it.template.isNotEmpty() }
        state?.groups?.groupBy { it.label.trim().lowercase() }?.values?.firstOrNull { it.size > 1 }?.let { same ->
            return DsResult.Failure(
                notExportable("Подписи групп палитры совпадают", mapOf("groups" to same.map { it.label })),
            )
        }
        val names = definitions.values.associate { it.id.toString() to it.name }
        return DsResult.Success(
            ExportedTenant(
                id = tenant.id,
                name = tenant.name.orEmpty().trim(),
                description = tenant.description,
                colorConfiguration = Json.encodeToJsonElement(
                    ColorConfigurationDto.serializer(),
                    ColorConfigurationDto.from(tenant.colorConfiguration),
                ).jsonObject,
                palette = state?.let { ArchivedPaletteCodec.encode(it, names) },
                values = exported,
            ),
        )
    }

    /** Значение в форме файла и хранимая форма, если импорт файла дал бы другое значение; `null` — значения нет. */
    @Suppress("ReturnCount")
    private fun exported(value: TenantTokenValue, definition: ExportedDefinition): DsResult<ExportedValue?> {
        val shown = value.value ?: return DsResult.Success(null)
        val platform = ThemeTokenPlatform.fromWire(value.platform) ?: return DsResult.Success(null)
        val type = ThemeTokenType.fromWire(definition.type) ?: value.tokenType
        val token = listOfNotNull(value.mode, definition.name).joinToString(".")
        if (unresolved(value, type, shown)) {
            return DsResult.Failure(
                notExportable(
                    "Ссылку на палитру не удалось раскрыть по палитре темы",
                    mapOf("tokens" to listOf(token)),
                ),
            )
        }
        val file = fileForm(type, platform, shown) ?: return DsResult.Failure(
            notExportable("Значение не помещается в форму файла theme fetch", mapOf("tokens" to listOf(token))),
        )
        val stored = requireNotNull(
            TokenValueShape.canonical(
                value.sourceValue ?: value.paletteRef?.let { JsonArray(listOf(JsonPrimitive(it))) } ?: shown,
            ),
        )
        val imported = requireNotNull(TokenValueShape.canonical(file)).let {
            if (type in ColorTokenFamily.TYPES) ColorValueShape.storedForm(platform, it) else it
        }
        return DsResult.Success(
            ExportedValue(
                tokenId = definition.id,
                platform = platform.wireValue,
                mode = value.mode?.takeIf(String::isNotBlank),
                file = file,
                stored = stored.takeIf { value.paletteRef != null || it != imported },
                overridden = value.overridden,
                detached = value.detached,
            ),
        )
    }

    /** Ссылка на палитру осталась в опубликованном значении: палитра темы её не раскрыла. */
    private fun unresolved(value: TenantTokenValue, type: ThemeTokenType?, shown: JsonElement): Boolean =
        value.paletteId != null ||
            type in ColorTokenFamily.TYPES && ValuePaletteReferences.find(shown).isNotEmpty() ||
            type == ThemeTokenType.SHADOW && ShadowLayerColors.references(shown).isNotEmpty()

    /**
     * Распаковка по типу, как `TokenValueNormalizer` в `theme fetch`, но строгая: несколько объектов типографики
     * или объект у web-формы размера дают `null`, а не первый элемент. Пустое значение пишется как есть.
     */
    private fun fileForm(type: ThemeTokenType?, platform: ThemeTokenPlatform, value: JsonElement): JsonElement? {
        // Пустое значение модель цветового семейства не принимает: такой архив импорт отклонил бы.
        if (value == JsonPrimitive("") || value == JsonArray(emptyList())) {
            return value.takeUnless { type in ColorTokenFamily.TYPES }
        }
        val single = (value as? JsonArray)?.singleOrNull() ?: value.takeIf { it !is JsonArray }
        return when (type) {
            ThemeTokenType.COLOR -> single?.takeIf { it is JsonPrimitive && it.isString }
            ThemeTokenType.TYPOGRAPHY, ThemeTokenType.FONT_FAMILY -> single as? JsonObject
            ThemeTokenType.SHAPE, ThemeTokenType.SPACING -> if (platform == ThemeTokenPlatform.WEB) {
                single?.takeIf { it is JsonPrimitive && it.isString }
            } else {
                single as? JsonObject
            }
            ThemeTokenType.GRADIENT, ThemeTokenType.SHADOW -> value as? JsonArray ?: JsonArray(listOf(value))
            null -> null
        }
    }
}
