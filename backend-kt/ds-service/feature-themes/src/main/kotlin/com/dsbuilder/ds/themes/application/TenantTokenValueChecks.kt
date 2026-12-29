package com.dsbuilder.ds.themes.application

import com.dsbuilder.ds.core.application.DsFailure
import com.dsbuilder.ds.core.domain.TokenValueShape
import com.dsbuilder.ds.themes.application.colortokens.ColorTokenRepository
import com.dsbuilder.ds.themes.application.colortokens.invalidTokenValue
import com.dsbuilder.ds.themes.application.colortokens.valueRule
import com.dsbuilder.ds.themes.application.palette.TenantPaletteRepository
import com.dsbuilder.ds.themes.domain.TenantTokenValueInput
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import com.dsbuilder.ds.themes.domain.colortokens.ColorTokenFamily
import com.dsbuilder.ds.themes.domain.colortokens.ColorValueShape
import com.dsbuilder.ds.themes.domain.palette.ShadowLayerColors
import java.util.UUID

/** Хранимая форма и проверка значений темы, общие для пакетной записи и создания темы со значениями. */
internal class TenantTokenValueChecks(
    private val tokens: ColorTokenRepository,
    private val palette: TenantPaletteRepository,
) {
    /**
     * Одиночные строки и объекты хранятся массивами. Сплошные значения iOS и Android цветовых и градиентных
     * токенов дополнительно приводятся из слоя `color` к `[<цвет>]`. Тип токенов запись не меняет.
     */
    suspend fun storedForm(values: List<TenantTokenValueInput>): List<TenantTokenValueInput> {
        if (values.isEmpty()) return values
        val colorTokens = colorTypes(values).keys
        return values.map { value ->
            val canonical = requireNotNull(TokenValueShape.canonical(value.value))
            val stored = if (value.tokenId in colorTokens) {
                ColorValueShape.storedForm(value.platform, canonical)
            } else {
                canonical
            }
            value.copy(value = stored)
        }
    }

    /** Первое недопустимое значение цветового или градиентного токена темы [tenantId] или `null`. */
    suspend fun colorViolation(tenantId: UUID, values: List<TenantTokenValueInput>): DsFailure? {
        if (values.isEmpty()) return null
        val types = colorTypes(values)
        val checked = values.filter { it.tokenId in types }
        if (checked.isEmpty()) return null
        val rule = palette.valueRule(tenantId)
        return checked.firstNotNullOfOrNull { value ->
            rule.validate(types.getValue(value.tokenId), value.platform, value.paletteId != null, value.value)
                ?.let { reason ->
                    val mode = value.mode?.wireValue.orEmpty()
                    invalidTokenValue("${value.tokenId}:${value.platform.wireValue}:$mode", reason)
                }
        }
    }

    /**
     * Первое недопустимое значение темы из архива: члены цветового семейства проверяются правилом семейства, где
     * допустимы и цвет, и градиент (тип семейства пересчитывается после записи), ссылки слоёв теней — по копии
     * шаблона палитры темы.
     */
    suspend fun archiveViolation(tenantId: UUID, values: List<TenantTokenValueInput>): DsFailure? {
        if (values.isEmpty()) return null
        val types = tokens.tokenTypes(values.map { it.tokenId }.distinct())
        val rule = palette.valueRule(tenantId)
        val template = palette.template(tenantId)
        return values.firstNotNullOfOrNull { value ->
            val reason = when (types[value.tokenId]) {
                in ColorTokenFamily.TYPES -> rule.validateColorToken(
                    value.platform,
                    value.paletteId != null,
                    value.value,
                )
                ThemeTokenType.SHADOW -> ShadowLayerColors.references(value.value)
                    .firstOrNull { template[it.ramp]?.containsKey(it.step) != true }
                    ?.let { "Ступени ${it.format()} нет в палитре темы" }
                else -> null
            }
            reason?.let {
                invalidTokenValue(
                    "${value.tokenId}:${value.platform.wireValue}:${value.mode?.wireValue.orEmpty()}",
                    it,
                )
            }
        }
    }

    private suspend fun colorTypes(values: List<TenantTokenValueInput>) =
        tokens.tokenTypes(values.map { it.tokenId }.distinct()).filterValues { it in ColorTokenFamily.TYPES }
}

/** В наборе есть две записи одной комбинации `tokenId + platform + mode`. */
internal fun List<TenantTokenValueInput>.hasDuplicateKey(): Boolean =
    map { "${it.tokenId}:${it.platform.wireValue}:${it.mode?.wireValue}" }.let { it.size != it.toSet().size }
