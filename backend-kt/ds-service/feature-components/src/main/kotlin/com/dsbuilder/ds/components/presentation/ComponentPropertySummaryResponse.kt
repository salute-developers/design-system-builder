@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.dsbuilder.ds.components.presentation

import com.dsbuilder.ds.components.domain.ComponentPropertySummary
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/** External nested property representation. */
@Serializable
data class ComponentPropertySummaryResponse(
    /** Id carried by this contract. */
    val id: String,
    /** Component id carried by this contract. */
    val componentId: String?,
    /** Name carried by this contract. */
    val name: String,
    /** Type carried by this contract. */
    val type: String,
    /** Default value carried by this contract. */
    val defaultValue: String?,
    /** Description carried by this contract. */
    val description: String?,
    /** Created at carried by this contract. */
    val createdAt: String,
    /** Updated at carried by this contract. */
    val updatedAt: String,
    /** Признак поддержки состояний; `null` — мета его ещё не сообщила. Пишется всегда. */
    val stateSupport: PropertyStateSupportResponse?,
    /** Платформенные параметры при явном include. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val platformParams: List<PropertyPlatformParamResponse>? = null,
    /** Упорядоченный список допустимых значений; пишется только у `enum`. */
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val values: List<String>? = null,
) {
    companion object {
        /** Performs the from operation. */
        fun from(
            value: ComponentPropertySummary,
            platformParams: List<PropertyPlatformParamResponse>? = null,
        ) = ComponentPropertySummaryResponse(
            value.id.toString(),
            value.componentId?.toString(),
            value.name,
            value.type,
            value.defaultValue,
            value.description,
            value.createdAt.toString(),
            value.updatedAt.toString(),
            value.stateSupport?.let(PropertyStateSupportResponse::from),
            platformParams,
            value.enumValues,
        )
    }
}
