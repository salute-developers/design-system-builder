package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ImportComponentConfig
import com.dsbuilder.ds.components.domain.ComponentConfig
import com.dsbuilder.ds.core.application.DesignSystemInitializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Производный ресурс: native преобразуется штатным клиентским кодеком до сборки backend. */
class ComposeComponentSeedResource(
    private val read: () -> String = {
        val path = "/dsbuilder/ds/seeds/compose-component-seeds.json"
        requireNotNull(ComposeComponentSeedResource::class.java.getResourceAsStream(path))
            .bufferedReader().use { it.readText() }
    },
) {
    internal data class Contents(val libraryId: String, val entries: List<ImportComponentConfig.Entry>)

    internal val contents: Contents by lazy { decodeComposeSeed(read) }
}

private fun decodeComposeSeed(read: () -> String): ComposeComponentSeedResource.Contents {
    val root = checked("Не удалось прочитать JSON пакета") { Json.parseToJsonElement(read()).jsonObject }
    val (library, platform) = checked("В разделе core отсутствует библиотека или платформа") {
        val core = root.getValue("core").jsonObject
        core.requiredName("libraryId") to core.requiredName("platform")
    }
    if (platform != "compose") {
        throw DesignSystemInitializationException(
            invalidComposeSeed("Для стартовых стилей Compose ожидается платформа compose, указана $platform"),
        )
    }
    val components = checked("Раздел components должен содержать непустой массив стилей") {
        root.getValue("components").jsonArray.also { require(it.isNotEmpty()) }
    }
    val entries = components.mapIndexed { index, item ->
        checked("Проверьте поля componentName, styleName и config в записи components[$index]") {
            val entry = item.jsonObject
            ImportComponentConfig.Entry(
                entry.requiredName("componentName"),
                entry.requiredName("styleName"),
                config(entry.getValue("config").jsonObject),
            )
        }
    }
    return ComposeComponentSeedResource.Contents(library, entries)
}

private inline fun <T> checked(reason: String, load: () -> T): T = try {
    load()
} catch (cause: java.io.IOException) {
    throw invalid(reason, cause)
} catch (cause: IllegalArgumentException) {
    throw invalid(reason, cause)
} catch (cause: NoSuchElementException) {
    throw invalid(reason, cause)
}

private fun invalid(reason: String, cause: Exception): DesignSystemInitializationException {
    org.slf4j.LoggerFactory.getLogger(
        ComposeComponentSeedResource::class.java,
    ).error("Invalid bundled Compose seed: {}", reason, cause)
    return DesignSystemInitializationException(invalidComposeSeed(reason))
}

private fun config(value: JsonObject): ComponentConfig = ComponentConfig(
    value.optional("rootVariationId"),
    value.optional("colorSchemeVariationId"),
    properties(value["invariants"]),
    value.array("defaults").map { ComponentConfig.Default(it.text("id"), scalar(it.getValue("value"))) },
    value.array("variations").map { axis ->
        ComponentConfig.Variation(
            axis.text("id"),
            axis.text("name"),
            axis.array("values").map { item ->
                ComponentConfig.VariationValue(
                    item.text("name"),
                    item["targets"]?.takeUnless { it == JsonNull }
                        ?.jsonArray?.map { target ->
                            ComponentConfig.Target(
                                target.jsonObject.array("properties").map {
                                    ComponentConfig.TargetProperty(it.text("id"), scalar(it.getValue("value")))
                                },
                            )
                        },
                    properties(item["properties"]),
                    item.optional("authoredId"),
                )
            },
            axis.optional("declaredType"),
        )
    },
)

private fun properties(value: JsonElement?): Map<String, ComponentConfig.Property> =
    value?.jsonObject.orEmpty().mapValues { (_, element) ->
        val property = element.jsonObject
        ComponentConfig.Property(
            null,
            property.text("type"),
            scalar(property["default"]?.takeUnless { it == JsonNull } ?: property["value"] ?: JsonNull),
            property["alpha"]?.takeUnless { it == JsonNull }?.let(::scalar),
            property["adjustment"]?.takeUnless { it == JsonNull }?.let(::scalar),
            property.array("states").map { state ->
                ComponentConfig.State(
                    state.getValue("state").jsonArray.map { it.jsonPrimitive.content },
                    scalar(state["value"] ?: JsonNull),
                    state["alpha"]?.takeUnless { it == JsonNull }?.let(::scalar),
                    state.optional("type"),
                )
            },
        )
    }

private fun scalar(value: JsonElement): ComponentConfig.Scalar = when (value) {
    JsonNull -> ComponentConfig.Scalar.Null
    is JsonPrimitive -> when {
        value.isString -> ComponentConfig.Scalar.Text(value.content)
        value.content in setOf("true", "false") -> ComponentConfig.Scalar.BooleanValue(value.content.toBoolean())
        else -> ComponentConfig.Scalar.Number(value.content)
    }
    is JsonArray -> ComponentConfig.Scalar.ArrayValue(value.map(::scalar))
    is JsonObject -> ComponentConfig.Scalar.ObjectValue(value.mapValues { scalar(it.value) })
}
private fun JsonObject.requiredName(key: String): String {
    val value = getValue(key).jsonPrimitive
    require(value.isString && value.content.isNotBlank())
    return value.content
}

private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content
private fun JsonObject.optional(name: String): String? =
    get(name)?.takeUnless { it == JsonNull }?.jsonPrimitive?.content
private fun JsonObject.array(name: String): List<JsonObject> =
    get(name)?.takeUnless { it == JsonNull }?.jsonArray.orEmpty().map { it.jsonObject }
