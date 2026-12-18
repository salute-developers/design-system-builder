package com.dsbuilder.ds.designsystems.data.imports

import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import com.dsbuilder.ds.designsystems.application.ImportedTokenValue
import com.dsbuilder.ds.designsystems.application.ParsedThemeArchive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Проверяет объявления и координаты значений, не выводя тип из строки Web. */
internal class ThemeArchiveParser(private val files: Map<String, ByteArray>) {
    private val types = setOf("color", "gradient", "fontFamily", "typography", "shadow", "shape", "spacing")
    private val platforms = listOf("web", "android", "ios")
    private val colorTypes = setOf("color", "gradient")

    fun parse(): DsResult<ParsedThemeArchive> {
        val meta = objectFile("meta.json")
        val name = (meta["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        require(name.isNotBlank()) { "meta.json: missing name" }
        val tokens = meta["tokens"] as? JsonArray ?: error("meta.json: missing tokens")
        val (definitions, declarations) = readDeclarations(tokens)
        val values = platforms.flatMap { platform ->
            types.filter { it in declarations.values }.flatMap { type ->
                valuesFrom(platform, type, declarations)
            }
        }
        require(values.map { Triple(it.name, it.platform, it.mode) }.distinct().size == values.size) {
            "Duplicate token value coordinate"
        }
        // Непустые файлы неизвестных типов нельзя молча потерять.
        files.keys.filter { path -> platforms.any { path.startsWith("$it/") } && path.endsWith(".json") }
            .forEach { path ->
                val platform = path.substringBefore('/')
                val type = path.removePrefix("$platform/${platform}_").removeSuffix(".json")
                require(type in types) { "$path: unsupported token type" }
                if (type !in declarations.values) require(objectFile(path).isEmpty()) { "$path: undeclared values" }
            }
        return DsResult.Success(ParsedThemeArchive(name, definitions, values))
    }

    private fun valuesFrom(
        platform: String,
        type: String,
        declarations: Map<String, String>,
    ): List<ImportedTokenValue> {
        val path = "$platform/${platform}_$type.json"
        return objectFile(path).mapNotNull { (rawName, value) ->
            require(declarations[rawName] == type) { "$path: undeclared token $rawName" }
            if (value == JsonNull || value == JsonPrimitive("") || value == JsonArray(emptyList())) {
                null
            } else {
                validateValue(path, rawName, type, platform, value)
                val (mode, normalized) = split(rawName)
                val stored = if (platform == "web" && type in colorTypes) WebRgbColor.toHex(value) else value
                ImportedTokenValue(normalized, platform, mode, stored, path, rawName)
            }
        }
    }

    private fun readDeclarations(
        tokens: JsonArray,
    ): Pair<List<ImportedTokenDefinition>, Map<String, String>> {
        val definitions = linkedMapOf<String, ImportedTokenDefinition>()
        val declarations = linkedMapOf<String, String>()
        tokens.forEach { raw ->
            val token = raw.jsonObject
            val rawName = (token["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: error("meta.json: token name is missing")
            val type = (token["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: error("meta.json: token type is missing")
            require(type in types && rawName.isNotBlank()) { "meta.json: unsupported token $rawName / $type" }
            require(declarations.put(rawName, type) == null) { "meta.json: duplicate token $rawName" }
            val normalized = split(rawName).second
            require(normalized.isNotBlank()) { "meta.json: empty token name after mode: $rawName" }
            val previous = definitions[normalized]
            require(previous == null || previous.type == type) { "meta.json: conflicting type $rawName" }
            if (previous == null) {
                definitions[normalized] = ImportedTokenDefinition(
                    normalized, type,
                    token["displayName"]?.jsonPrimitive?.contentOrNull,
                    token["description"]?.jsonPrimitive?.contentOrNull,
                    token["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                )
            }
        }
        require(definitions.isNotEmpty()) { "meta.json: empty tokens" }
        return definitions.values.toList() to declarations
    }

    private fun objectFile(path: String): JsonObject {
        val bytes = files[path] ?: error("$path: required file is missing")
        return try {
            UniqueJsonReader(bytes.decodeToString(throwOnInvalidSequence = true)).read().jsonObject
        } catch (_: java.nio.charset.CharacterCodingException) {
            error("$path: invalid UTF-8")
        } catch (_: IllegalArgumentException) {
            error("$path: invalid JSON or duplicate keys")
        } catch (_: IllegalStateException) {
            error("$path: invalid JSON or duplicate keys")
        }
    }

    private fun split(name: String): Pair<String?, String> = when {
        name.startsWith("dark.") -> "dark" to name.removePrefix("dark.")
        name.startsWith("light.") -> "light" to name.removePrefix("light.")
        else -> null to name
    }

    private fun validateValue(path: String, name: String, type: String, platform: String, value: JsonElement) {
        require(type in setOf("gradient", "shadow") || value !is JsonArray || value.size == 1) {
            "$path: $type expects one value for $name"
        }
        val valid = when (type) {
            "color", "gradient" -> strings(value) || platform != "web" && objects(value)
            "typography", "fontFamily" -> objects(value)
            "shape", "spacing" -> if (platform == "web") strings(value) else objects(value)
            "shadow" -> if (platform == "web") {
                strings(value)
            } else {
                objects(value)
            }
            else -> false
        }
        require(valid) { "$path: invalid $type value for $name" }
    }

    private fun strings(value: JsonElement): Boolean =
        value is JsonPrimitive && value.isString ||
            value is JsonArray && value.all { it is JsonPrimitive && it.isString }

    // Полный набор видов и поля слоёв проверяет общая модель темы в транзакции импорта.
    private fun objects(value: JsonElement): Boolean =
        value is JsonObject || value is JsonArray && value.all { it is JsonObject }
}
