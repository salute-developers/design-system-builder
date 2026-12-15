package com.dsbuilder.ds.themes.application.typography

import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.TokenValueWrite
import com.dsbuilder.ds.core.application.TokenValueWritePolicy
import com.dsbuilder.ds.themes.application.colortokens.ColorTokenRepository
import com.dsbuilder.ds.themes.application.colortokens.invalidTokenValue
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import com.dsbuilder.ds.themes.domain.typography.TypographyPlatformValues
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.util.UUID

/**
 * Правило формы значения типографики для общих маршрутов `token-values` (`POST` и `PATCH`): переданное значение
 * токена типа `typography` — JSON-объект или массив ровно из одного объекта — хранится массивом из одного объекта.
 * Строка (в том числе строковый JSON), число, логическое значение и другие массивы отклоняются кодом
 * `INVALID_TOKEN_VALUE` с адресом `<tokenId>:<platform>`. Значение без поля `value` в запросе и значения токенов
 * других типов не проверяются.
 */
class TypographyTokenValueWritePolicy(private val tokens: ColorTokenRepository) : TokenValueWritePolicy {
    override suspend fun prepare(write: TokenValueWrite): DsResult<JsonElement?> {
        val value = write.value?.takeIf { write.valueProvided && it != JsonNull }
        if (value == null || !isTypography(write.tokenId)) return DsResult.Success(write.value)
        return TypographyPlatformValues.storedForm(value)
            ?.let { DsResult.Success(it) }
            ?: DsResult.Failure(invalidTokenValue("${write.tokenId}:${write.platform}", INVALID_SHAPE_MESSAGE))
    }

    /** Значения типографики на другие токены не влияют. */
    override suspend fun afterWrite(tokenId: UUID) = Unit

    private suspend fun isTypography(tokenId: UUID): Boolean =
        tokens.tokenTypes(listOf(tokenId))[tokenId] == ThemeTokenType.TYPOGRAPHY

    private companion object {
        const val INVALID_SHAPE_MESSAGE =
            "Значение типографики должно быть JSON-объектом или массивом из одного объекта, а не строкой"
    }
}
