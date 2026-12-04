package com.dsbuilder.ds.tokens.presentation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** Legacy-compatible create-token-value payload. */
@Serializable
data class CreateTokenValueRequest(
    /** Tokenid carried by this contract. */
    val tokenId: String? = null,
    /** Tenantid carried by this contract. */
    val tenantId: String? = null,
    /** Paletteid carried by this contract. */
    val paletteId: String? = null,
    /** Platform carried by this contract. */
    val platform: String? = null,
    /** Mode carried by this contract. */
    val mode: String? = null,
    /** Одиночная непустая строка или объект после предметной проверки сохраняются массивом из одного элемента. */
    val value: JsonElement? = null,
)
