package com.dsbuilder.frontend.feature.theme.domain

import kotlinx.serialization.json.JsonArray

/**
 * Meta с пометкой о нормализации в описании токенов, у которых нормализация изменила градиент iOS или Android в этом
 * режиме. Описание общее для платформ, поэтому пометка называет обе. Имя токена в meta — `режим.имя`.
 */
internal fun TenantMeta.withNormalizationNotes(values: List<TokenValue>, tokensById: Map<String, Token>): TenantMeta {
    val normalized = values.filter { it.normalizedFor(tokensById.getValue(it.tokenId)) }
        .map { listOfNotNull(it.mode?.ifBlank { null }, tokensById.getValue(it.tokenId).name).joinToString(".") }
    return copy(tokens = tokens.map { it.takeUnless { token -> token.name in normalized } ?: it.noted() })
}

private fun TokenValue.normalizedFor(token: Token): Boolean {
    val layers = JsonArray(value.orEmpty())
    // Web и не градиент нормализация не трогает.
    val native = NATIVE_GRADIENT_PLATFORMS[platform].takeIf { token.type == GRADIENT_TYPE } ?: return false
    return NativeGradientNormalizer.normalize(native, layers) != layers
}

/** Токен с пометкой в описании: пробелы в конце отбрасываются, перед пометкой ставится точка, если её нет. */
private fun TenantMetaToken.noted(): TenantMetaToken {
    val text = description.trimEnd()
    val dot = text.lastOrNull()?.takeIf { it !in SENTENCE_ENDINGS }?.let { "." }.orEmpty()
    return copy(description = "$text$dot $NORMALIZATION_NOTE".trim())
}

private const val NORMALIZATION_NOTE = "Градиент нормализован для iOS и Android"
private val SENTENCE_ENDINGS = setOf('.', '!', '?')
