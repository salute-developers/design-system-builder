package com.dsbuilder.frontend.feature.theme.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/**
 * Нормализует backend `TokenValue.value` по типу token для local SDDS output.
 */
internal class TokenValueNormalizer {
    fun normalize(
        token: Token,
        tokenValue: TokenValue,
    ): TokenValueNormalizationResult =
        normalizers[token.type]?.invoke(token, tokenValue) ?: TokenValueNormalizationResult.Failed(
            "Error: Unsupported token type `${token.type}` for token `${token.name}`.",
        )

    private val normalizers = mapOf(
        COLOR_TYPE to ::normalizeSingleString,
        TYPOGRAPHY_TYPE to ::normalizeSingleObject,
        FONT_FAMILY_TYPE to ::normalizeSingleObject,
        SHAPE_TYPE to ::normalizePlatformScalarOrObject,
        SPACING_TYPE to ::normalizePlatformScalarOrObject,
        GRADIENT_TYPE to ::normalizeGradient,
        SHADOW_TYPE to ::normalizeArray,
    )

    private fun normalizeSingleString(
        token: Token,
        tokenValue: TokenValue,
    ): TokenValueNormalizationResult {
        val onlyValue = tokenValue.value?.singleOrNull()
        val stringValue = onlyValue
            ?.takeIf { it is JsonPrimitive && it.isString }
            ?.jsonPrimitive
            ?.content

        return if (stringValue == null) {
            TokenValueNormalizationResult.Failed(
                "Error: Invalid value shape for `${token.name}`. Token type `color` expects one string value.",
            )
        } else {
            TokenValueNormalizationResult.Success(JsonPrimitive(stringValue))
        }
    }

    private fun normalizeSingleObject(
        token: Token,
        tokenValue: TokenValue,
    ): TokenValueNormalizationResult {
        val objectValue = tokenValue.value?.firstOrNull() as? JsonObject

        return if (objectValue == null) {
            TokenValueNormalizationResult.Failed(
                "Error: Invalid value shape for `${token.name}`. Token type `${token.type}` expects an object value.",
            )
        } else {
            TokenValueNormalizationResult.Success(objectValue)
        }
    }

    private fun normalizePlatformScalarOrObject(
        token: Token,
        tokenValue: TokenValue,
    ): TokenValueNormalizationResult {
        val onlyValue = tokenValue.value?.singleOrNull()
        val objectValue = onlyValue as? JsonObject
        val webStringValue = onlyValue
            ?.takeIf { tokenValue.platform == Platform.WEB && it is JsonPrimitive && it.isString }

        return when {
            objectValue != null -> TokenValueNormalizationResult.Success(objectValue)
            webStringValue != null -> TokenValueNormalizationResult.Success(webStringValue)
            else -> TokenValueNormalizationResult.Failed(
                "Error: Invalid value shape for `${token.name}`. Token type `${token.type}` expects an object value " +
                    "or a web string value.",
            )
        }
    }

    /**
     * Градиент iOS и Android — с нормализованными стопами и углами: генераторы plasma принимают только 0..1 и
     * −360…360. Углы, которые в этот диапазон не сдвигаются, — ошибка: генерация всей темы на них упадёт.
     */
    private fun normalizeGradient(
        token: Token,
        tokenValue: TokenValue,
    ): TokenValueNormalizationResult {
        val result = normalizeArray(token, tokenValue)
        val native = NATIVE_GRADIENT_PLATFORMS[tokenValue.platform]
        if (native == null || result !is TokenValueNormalizationResult.Success) return result
        val normalized = NativeGradientNormalizer.normalize(native, result.value)
        val angles = NativeGradientNormalizer.outOfRangeAngles(normalized)
        return if (angles == null) {
            TokenValueNormalizationResult.Success(normalized)
        } else {
            TokenValueNormalizationResult.Failed(
                "Error: Gradient angles ${angles.joinToString("…") { it.toString().removeSuffix(".0") }}° of " +
                    "`${token.name}` on ${tokenValue.platform.directoryName} are outside -360..360 " +
                    "and cannot be shifted there by whole turns. Change the platform value.",
            )
        }
    }

    private fun normalizeArray(
        token: Token,
        tokenValue: TokenValue,
    ): TokenValueNormalizationResult =
        tokenValue.value?.let { TokenValueNormalizationResult.Success(JsonArray(it)) }
            ?: TokenValueNormalizationResult.Failed(
                "Error: Invalid value shape for `${token.name}`. Token type `${token.type}` expects an array value.",
            )
}

internal sealed interface TokenValueNormalizationResult {
    data class Success(
        val value: JsonElement,
    ) : TokenValueNormalizationResult

    data class Failed(
        val message: String,
    ) : TokenValueNormalizationResult
}

/** Платформы, градиент которых нормализуется: web передаётся как есть. */
internal val NATIVE_GRADIENT_PLATFORMS = mapOf(
    Platform.IOS to NativeGradientPlatform.IOS,
    Platform.ANDROID to NativeGradientPlatform.ANDROID,
)
