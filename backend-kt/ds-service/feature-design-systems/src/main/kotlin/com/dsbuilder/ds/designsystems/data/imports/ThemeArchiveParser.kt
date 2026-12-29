package com.dsbuilder.ds.designsystems.data.imports

import com.dsbuilder.ds.core.application.DsResult
import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import com.dsbuilder.ds.designsystems.application.ImportedTokenValue
import com.dsbuilder.ds.designsystems.application.ParsedArchiveTenant
import com.dsbuilder.ds.designsystems.application.ParsedDesignSystemArchive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Разбирает архив в раскладке `.sdds/tenants/` от `dsbuilder theme fetch`: папка на тему с `meta.json`, файлами
 * значений и необязательным `tenant.json`, в корне необязательный `palette.json`. Тип значения из строки Web не
 * выводится.
 */
internal class ThemeArchiveParser(files: Map<String, ByteArray>) {
    // React Native генератор не поддерживает: его файлы в папке темы молча пропускаются, как раньше.
    private val files = files.filterKeys { !isServiceEntry(it) && it.split('/').getOrNull(1) != "reactNative" }

    fun parse(): DsResult<ParsedDesignSystemArchive> {
        val roots = files.keys.filter { '/' !in it }
        require("meta.json" !in roots) {
            "meta.json: архив прежнего формата — тема должна лежать в своей папке, как в .sdds/tenants"
        }
        roots.firstOrNull { it != ROOT_PALETTE }?.let { error("$it: лишний файл в корне архива") }
        val directories = files.keys.filter { '/' in it }.groupBy { it.substringBefore('/') }
        val tenants = directories.map { (directory, paths) ->
            if ("$directory/meta.json" !in paths) missingMeta(directory, directories.keys)
            tenant(directory, paths)
        }
        require(tenants.isNotEmpty()) { "Архив не содержит ни одной папки темы с meta.json" }
        tenants.groupBy { it.name.lowercase() }.values.firstOrNull { it.size > 1 }?.let { same ->
            error("Повторяется имя темы ${same.first().name}: ${same.joinToString { it.directory }}")
        }
        val sorted = tenants.sortedWith(compareBy<ParsedArchiveTenant> { it.name.lowercase() }.thenBy { it.name })
        checkDefinitionTypes(sorted)
        return DsResult.Success(ParsedDesignSystemArchive(sorted))
    }

    private fun missingMeta(directory: String, directories: Set<String>): Nothing {
        val nested = directories.size == 1 && files.keys.any {
            it.startsWith("$directory/") && it.count { char -> char == '/' } == 2 && it.endsWith("/meta.json")
        }
        if (nested) error("$directory: упакован сам каталог — упакуйте его содержимое, папки тем должны лежать в корне")
        error("$directory: в папке нет meta.json")
    }

    private fun tenant(directory: String, paths: List<String>): ParsedArchiveTenant {
        paths.forEach { path ->
            val inner = path.removePrefix("$directory/")
            require(inner == "meta.json" || inner == TENANT_FILE || valueFile(inner) != null) {
                "$path: лишний файл в папке темы"
            }
        }
        val meta = objectFile("$directory/meta.json")
        val name = normalizedName((meta["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty())
        require(name.isNotEmpty()) { "$directory/meta.json: missing name" }
        require(name.length <= MAX_NAME) { "$directory/meta.json: name is longer than $MAX_NAME" }
        val tokens = meta["tokens"] as? JsonArray ?: error("$directory/meta.json: missing tokens")
        val (definitions, declarations) = readDeclarations("$directory/meta.json", tokens)
        val tenantFile = "$directory/$TENANT_FILE"
        val details = if (tenantFile in paths) objectFile(tenantFile) else JsonObject(emptyMap())
        details.keys.firstOrNull { it !in TENANT_FIELDS }?.let { error("$tenantFile: unknown field $it") }
        val fileValues = paths.mapNotNull { path -> valueFile(path.removePrefix("$directory/"))?.let { path to it } }
            .sortedWith(compareBy({ platforms.indexOf(it.second.first) }, { it.first }))
            .flatMap { (path, coordinate) -> valuesFrom(path, coordinate.first, coordinate.second, declarations) }
        require(
            fileValues.map { Triple(it.name.lowercase(), it.platform, it.mode) }.distinct().size == fileValues.size,
        ) {
            "$directory: duplicate token value coordinate"
        }
        val flags = flags(tenantFile, details["flags"], fileValues)
        val stored = stored(tenantFile, details["stored"], fileValues, declarations)
        val values = fileValues.map { value ->
            val key = value.platform to value.key
            value.copy(
                stored = stored[key],
                overridden = key in flags.getValue(OVERRIDDEN),
                detached = key in flags.getValue(DETACHED),
            )
        }
        return ParsedArchiveTenant(
            name = name,
            directory = directory,
            description = optionalString(tenantFile, details, "description")?.trim()?.also {
                require(it.length <= MAX_DESCRIPTION) { "$tenantFile: description is longer than $MAX_DESCRIPTION" }
            },
            colorConfiguration = optionalObject(tenantFile, details, "colorConfiguration"),
            palette = optionalObject(tenantFile, details, "palette"),
            definitions = definitions,
            values = values,
        )
    }

    /** Платформа и тип файла значений `<platform>/<platform>_<type>.json` или `null`. */
    private fun valueFile(inner: String): Pair<String, String>? {
        val platform = inner.substringBefore('/', "")
        if (platform !in platforms) return null
        val type = inner.removePrefix("$platform/${platform}_").removeSuffix(".json")
        return (platform to type).takeIf { inner == "$platform/${platform}_$type.json" && type in types }
    }

    private fun valuesFrom(
        path: String,
        platform: String,
        type: String,
        declarations: Map<String, String>,
    ): List<ImportedTokenValue> = objectFile(path).mapNotNull { (rawName, value) ->
        require(declarations[rawName] == type) { "$path: undeclared token $rawName" }
        if (value == JsonNull) return@mapNotNull null
        if (!isEmpty(value)) validateValue(path, rawName, type, platform, value)
        val (mode, normalized) = split(rawName)
        val stored = if (platform == "web" && type in colorTypes) WebRgbColor.toHex(value) else value
        ImportedTokenValue(normalized, platform, mode, stored, path, rawName)
    }

    private fun flags(
        path: String,
        element: JsonElement?,
        values: List<ImportedTokenValue>,
    ): Map<String, Set<Pair<String, String>>> {
        val result = mapOf(OVERRIDDEN to hashSetOf<Pair<String, String>>(), DETACHED to hashSetOf())
        if (element == null || element == JsonNull) return result
        val known = values.mapTo(hashSetOf()) { it.platform to it.key }
        byPlatform(path, "flags", element).forEach { (platform, value) ->
            val kinds = value as? JsonObject ?: error("$path: flags.$platform must be an object")
            kinds.forEach { (kind, keys) ->
                val target = result[kind] ?: error("$path: unknown flag $kind")
                val names = (keys as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                    ?: error("$path: flags.$platform.$kind must be an array of keys")
                names.forEach { key ->
                    require(key != null && (platform to key) in known) {
                        "$path: flags.$platform.$kind names a key without a value: $key"
                    }
                    target.add(platform to key)
                }
            }
        }
        return result
    }

    private fun stored(
        path: String,
        element: JsonElement?,
        values: List<ImportedTokenValue>,
        declarations: Map<String, String>,
    ): Map<Pair<String, String>, JsonElement> {
        if (element == null || element == JsonNull) return emptyMap()
        val known = values.associateBy { it.platform to it.key }
        return byPlatform(path, "stored", element).flatMap { (platform, value) ->
            val entries = value as? JsonObject ?: error("$path: stored.$platform must be an object")
            entries.map { (key, stored) ->
                requireNotNull(known[platform to key]) { "$path: stored.$platform names a key without a value: $key" }
                require(stored != JsonNull) { "$path: stored.$platform.$key is null" }
                if (!isEmpty(stored)) validateValue(path, key, declarations.getValue(key), platform, stored)
                (platform to key) to stored
            }
        }.toMap()
    }

    private fun byPlatform(path: String, field: String, element: JsonElement): JsonObject {
        val value = element as? JsonObject ?: error("$path: $field must be an object")
        value.keys.firstOrNull { it !in platforms }?.let { error("$path: $field: unknown platform $it") }
        return value
    }

    private fun readDeclarations(
        path: String,
        tokens: JsonArray,
    ): Pair<List<ImportedTokenDefinition>, Map<String, String>> {
        val definitions = linkedMapOf<String, ImportedTokenDefinition>()
        val noted = mutableMapOf<String, Boolean>()
        val declarations = linkedMapOf<String, String>()
        tokens.forEach { raw ->
            val declared = declaration(path, raw)
            require(declarations.put(declared.rawName, declared.type) == null) {
                "$path: duplicate token ${declared.rawName}"
            }
            val key = declared.name.lowercase()
            val previous = definitions[key]
            require(
                previous == null || previous.type == declared.type,
            ) { "$path: conflicting type ${declared.rawName}" }
            // `theme fetch` помечает описание только у режима с нормализованным градиентом: запись без пометки точнее.
            val replaces = previous == null || noted[key] == true && !declared.noted
            if (replaces) {
                definitions[key] = declared.definition
                noted[key] = declared.noted
            }
        }
        return definitions.values.toList() to declarations
    }

    /** Объявление `meta.json` по правилам API создания токена: без пробелов по краям, длины полей, один режим. */
    private fun declaration(path: String, raw: JsonElement): Declared {
        val token = raw as? JsonObject ?: error("$path: token must be an object")
        val rawName = text(token["name"]) ?: error("$path: token name is missing")
        val type = text(token["type"]) ?: error("$path: token type is missing")
        require(type in types && rawName.isNotBlank()) { "$path: unsupported token $rawName / $type" }
        require(rawName == rawName.trim() && rawName.length <= MAX_NAME) { "$path: invalid token name $rawName" }
        val normalized = split(rawName).second
        require(normalized.isNotBlank()) { "$path: empty token name after mode: $rawName" }
        require(split(normalized).first == null) { "$path: token name repeats the mode prefix: $rawName" }
        val displayName = text(token["displayName"])
        val description = text(token["description"])
        require((displayName?.length ?: 0) <= MAX_NAME && (description?.length ?: 0) <= MAX_DESCRIPTION) {
            "$path: displayName or description of $rawName is too long"
        }
        val definition = ImportedTokenDefinition(
            normalized,
            type,
            displayName,
            description?.let(::withoutNormalizationNote),
            (token["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true,
        )
        return Declared(rawName, type, normalized, description?.endsWith(NORMALIZATION_NOTE) == true, definition)
    }

    private class Declared(
        val rawName: String,
        val type: String,
        val name: String,
        val noted: Boolean,
        val definition: ImportedTokenDefinition,
    )

    private fun checkDefinitionTypes(tenants: List<ParsedArchiveTenant>) {
        tenants.flatMap { tenant -> tenant.definitions.map { it to tenant.directory } }
            .groupBy { (definition, _) -> definition.name.lowercase() }
            .forEach { (_, declared) ->
                if (declared.map { it.first.type }.distinct().size > 1) {
                    error(
                        "Токен ${declared.first().first.name} объявлен с разными типами в папках " +
                            declared.joinToString { (definition, directory) -> "$directory (${definition.type})" },
                    )
                }
            }
    }

    private fun objectFile(path: String): JsonObject {
        val bytes = files[path] ?: error("$path: required file is missing")
        val parsed = try {
            UniqueJsonReader(bytes.decodeToString(throwOnInvalidSequence = true)).read()
        } catch (_: java.nio.charset.CharacterCodingException) {
            error("$path: invalid UTF-8")
        } catch (_: IllegalArgumentException) {
            error("$path: invalid JSON or duplicate keys")
        } catch (_: IllegalStateException) {
            error("$path: invalid JSON or duplicate keys")
        }
        return parsed as? JsonObject ?: error("$path: JSON object expected")
    }

    private fun optionalString(path: String, details: JsonObject, field: String): String? =
        when (val value = details[field]) {
            null, JsonNull -> null
            is JsonPrimitive -> value.takeIf { it.isString }?.content ?: error("$path: $field must be a string")
            else -> error("$path: $field must be a string")
        }

    private fun optionalObject(path: String, details: JsonObject, field: String): JsonObject? =
        when (val value = details[field]) {
            null, JsonNull -> null
            is JsonObject -> value
            else -> error("$path: $field must be an object")
        }

    private fun text(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun split(name: String): Pair<String?, String> = when {
        name.startsWith("dark.") -> "dark" to name.removePrefix("dark.")
        name.startsWith("light.") -> "light" to name.removePrefix("light.")
        else -> null to name
    }

    private fun isEmpty(value: JsonElement) = value == JsonPrimitive("") || value == JsonArray(emptyList())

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

    companion object {
        private val types = setOf("color", "gradient", "fontFamily", "typography", "shadow", "shape", "spacing")
        private val platforms = listOf("web", "android", "ios")
        private val colorTypes = setOf("color", "gradient")
        private val TENANT_FIELDS = setOf("description", "colorConfiguration", "palette", "flags", "stored")
        private const val TENANT_FILE = "tenant.json"
        private const val ROOT_PALETTE = "palette.json"
        private const val OVERRIDDEN = "overridden"
        private const val DETACHED = "detached"
        private const val MAX_NAME = 255
        private const val MAX_DESCRIPTION = 1000

        /** Пометка, которую `theme fetch` дописывает к описанию токена с нормализованным градиентом. */
        const val NORMALIZATION_NOTE = "Градиент нормализован для iOS и Android"

        /** Служебные записи архиваторов: `__MACOSX/`, `.DS_Store`, `._*`. */
        fun isServiceEntry(path: String): Boolean {
            val segments = path.removeSuffix("/").split('/')
            return segments.first() == "__MACOSX" || segments.last() == ".DS_Store" ||
                segments.last().startsWith("._")
        }

        /** Имя темы так, как его нормализует API тем: обрезка и схлопывание пробелов. */
        fun normalizedName(value: String): String = value.trim().replace(Regex("\\s+"), " ")

        /** Описание без пометки `theme fetch` о нормализованном градиенте в конце. */
        fun withoutNormalizationNote(value: String): String = when {
            // `theme fetch` дописывает к описанию без знака конца предложения точку перед пометкой.
            value.endsWith(". $NORMALIZATION_NOTE") -> value.removeSuffix(". $NORMALIZATION_NOTE").trimEnd()
            value.endsWith(NORMALIZATION_NOTE) -> value.removeSuffix(NORMALIZATION_NOTE).trimEnd()
            else -> value
        }
    }
}
