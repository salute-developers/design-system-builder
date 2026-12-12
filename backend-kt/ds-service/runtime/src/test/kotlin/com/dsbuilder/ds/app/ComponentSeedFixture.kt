package com.dsbuilder.ds.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.DriverManager
import java.util.UUID

/** Глобальный слой компонентов для интеграционных тестов: компоненты, свойства и параметры платформ из сида. */
internal object ComponentSeedFixture {
    /** Глобальные компоненты web и их свойства: каталог должен быть загружен до создания ДС. */
    fun seed(postgres: PostgreSQLContainer<Nothing>): Map<String, UUID> =
        seed(postgres.jdbcUrl, postgres.username, postgres.password)

    /**
     * Тот же полный каталог в отдельной БД сценария, созданной из мигрированного шаблона. Свойства [omit]
     * (компонент и имя) не заводятся: после снимка Core свойство каталога уже не удалить.
     */
    fun seed(
        jdbcUrl: String,
        username: String,
        password: String,
        omit: Set<Pair<String, String>> = emptySet(),
    ): Map<String, UUID> {
        val root = requireNotNull(javaClass.getResourceAsStream("/dsbuilder/ds/seeds/component-seeds.json"))
            .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        val componentIds = linkedMapOf<String, UUID>()
        DriverManager.getConnection(jdbcUrl, username, password).use { connection ->
            connection.autoCommit = false
            root.getValue("components").jsonArray.forEach { element ->
                val component = element.jsonObject
                val componentName = component.getValue("name").jsonPrimitive.content
                val componentId = connection.prepareStatement(
                    "INSERT INTO components (name, description, platform) VALUES (?, '', 'web') RETURNING id",
                ).use { statement ->
                    statement.setString(1, componentName)
                    statement.executeQuery().use { rows ->
                        rows.next()
                        rows.getObject(1, UUID::class.java)
                    }
                }
                componentIds[componentName] = componentId
                val propertyNames = linkedSetOf<String>()
                component.getValue("propertyVariations").jsonArray.forEach {
                    propertyNames += it.jsonObject.getValue("property").jsonPrimitive.content
                }
                collectPropertyNames(component.getValue("appearances"), propertyNames)
                val tokenPropertyTypes = mutableMapOf<String, String>()
                collectTokenPropertyTypes(component.getValue("appearances"), tokenPropertyTypes)
                // Рантайм-пропы есть у компонента и без значений в сидах: их приносит API-мета ядра.
                ENUM_PROPERTIES.keys.filter { it.first == componentName }.forEach { propertyNames += it.second }
                propertyNames.removeAll { (componentName to it) in omit }
                propertyNames.forEach { propertyName ->
                    val enum = ENUM_PROPERTIES[componentName to propertyName]
                    val propertyId = connection.prepareStatement(
                        "INSERT INTO properties (component_id, name, type, enum_values, default_value) " +
                            "VALUES (?, ?, ?::property_type, ?, ?) RETURNING id",
                    ).use { statement ->
                        statement.setObject(1, componentId)
                        statement.setString(2, propertyName)
                        statement.setString(
                            3,
                            if (enum == null) tokenPropertyTypes[propertyName] ?: "value" else "enum",
                        )
                        statement.setArray(4, enum?.let { connection.createArrayOf("text", it.values.toTypedArray()) })
                        statement.setString(5, enum?.default)
                        statement.executeQuery().use { rows ->
                            rows.next()
                            rows.getObject(1, UUID::class.java)
                        }
                    }
                    val params = linkedSetOf<Pair<String, String>>()
                    collectAdjustments(component.getValue("appearances"), propertyName, params)
                    params.forEach { (platform, name) ->
                        connection.prepareStatement(
                            "INSERT INTO property_platform_params (property_id, platform, name) " +
                                "VALUES (?, ?::component_platform, ?)",
                        ).use { statement ->
                            statement.setObject(1, propertyId)
                            statement.setString(2, platform)
                            statement.setString(3, name)
                            statement.executeUpdate()
                        }
                    }
                }
            }
            connection.commit()
        }
        importFixtureCore(jdbcUrl, username, password)
        return componentIds
    }

    /** Рантайм-проп ядра: допустимые значения и значение по умолчанию из API-меты. */
    class EnumProperty(val values: List<String>, val default: String)

    /** Свойства `enum` глобального слоя по компоненту и имени, как их заводит импорт API-меты web. */
    val ENUM_PROPERTIES = mapOf(
        ("TextField" to "labelPlacement") to EnumProperty(listOf("none", "outer", "inner"), "outer"),
    )

    private fun collectPropertyNames(value: JsonElement, target: MutableSet<String>) {
        when (value) {
            is JsonArray -> value.forEach { collectPropertyNames(it, target) }
            is JsonObject -> {
                value["prop"]?.jsonPrimitive?.content?.let(target::add)
                value.values.forEach { collectPropertyNames(it, target) }
            }
            else -> Unit
        }
    }

    // The fixture has no API meta. Token prefixes in the bundled seed establish these property types;
    // literal-only CSS properties retain the generic value type.
    private fun collectTokenPropertyTypes(value: JsonElement, target: MutableMap<String, String>) {
        when (value) {
            is JsonArray -> value.forEach { collectTokenPropertyTypes(it, target) }
            is JsonObject -> {
                val property = value["prop"]?.jsonPrimitive?.content
                val literal = value["value"]?.jsonPrimitive?.content
                val token = value["token"]?.jsonPrimitive?.content ?: literal?.takeIf {
                    it.startsWith("body.") || it.startsWith("header.") || it.startsWith("down.")
                }
                if (property != null && token != null) {
                    target[property] = when (token.substringBefore('.')) {
                        "text", "surface", "overlay", "outline", "data", "syntax" -> "color"
                        "round" -> "shape"
                        "body", "header" -> "typography"
                        "down" -> "shadow"
                        else -> error("Unknown seed token type: $token")
                    }
                }
                value.values.forEach { collectTokenPropertyTypes(it, target) }
            }
            else -> Unit
        }
    }

    private fun collectAdjustments(
        value: JsonElement,
        propertyName: String,
        target: MutableSet<Pair<String, String>>,
        currentProperty: String? = null,
    ) {
        when (value) {
            is JsonArray -> value.forEach { collectAdjustments(it, propertyName, target, currentProperty) }
            is JsonObject -> {
                val property = value["prop"]?.jsonPrimitive?.content ?: currentProperty
                if (property == propertyName) {
                    value["adjust"]?.jsonArray?.forEach { adjustment ->
                        val entry = adjustment.jsonObject
                        target += entry.getValue("platform").jsonPrimitive.content to
                            entry.getValue("param").jsonPrimitive.content
                    }
                }
                value.values.forEach { collectAdjustments(it, propertyName, target, property) }
            }
            else -> Unit
        }
    }
}
