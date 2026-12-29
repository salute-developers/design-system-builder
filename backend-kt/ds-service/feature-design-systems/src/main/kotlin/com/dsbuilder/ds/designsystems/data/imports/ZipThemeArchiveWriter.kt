package com.dsbuilder.ds.designsystems.data.imports

import com.dsbuilder.ds.designsystems.application.DesignSystemArchive
import com.dsbuilder.ds.designsystems.application.ExportedDefinition
import com.dsbuilder.ds.designsystems.application.ExportedTenant
import com.dsbuilder.ds.designsystems.application.ExportedValue
import com.dsbuilder.ds.designsystems.application.ThemeArchiveWriter
import com.dsbuilder.ds.designsystems.application.WrittenArchive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Пишет архив в раскладке `.sdds/tenants/` от `dsbuilder theme fetch` (`ThemeWritePlanBuilder`, `LocalThemeFileWriter`):
 * корневой `palette.json`, папка темы с `meta.json` и файлами значений, плюс `tenant.json` с тем, чего нет в выгрузке.
 */
class ZipThemeArchiveWriter : ThemeArchiveWriter {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    override fun write(archive: DesignSystemArchive): WrittenArchive {
        val definitions = archive.definitions.associateBy { it.id }
        val files = linkedMapOf<String, ByteArray>()
        files[ROOT_PALETTE] = encode(archive.palette)
        directories(archive.tenants).forEach { (tenant, directory) ->
            files["$directory/meta.json"] = encode(meta(tenant, archive.definitions, archive.designSystemId))
            valueFiles(tenant, definitions).forEach { (path, content) -> files["$directory/$path"] = encode(content) }
            files["$directory/tenant.json"] = encode(details(tenant, definitions))
        }
        val bytes = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                files.forEach { (path, content) ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(content)
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        return WrittenArchive(
            bytes,
            files.size,
            files.values.sumOf { it.size.toLong() },
            files.values.maxOfOrNull { it.size.toLong() } ?: 0,
        )
    }

    private fun encode(value: JsonElement): ByteArray = json.encodeToString(
        JsonElement.serializer(),
        value,
    ).toByteArray()

    /** `meta.json` темы: все определения, у значений по режимам — с префиксом режима, как в `theme fetch`. */
    private fun meta(
        tenant: ExportedTenant,
        definitions: List<ExportedDefinition>,
        designSystemId: UUID,
    ): JsonObject = buildJsonObject {
        put("name", tenant.name)
        put("version", "latest")
        val modes = tenant.values.groupBy { it.tokenId }
        put(
            "tokens",
            buildJsonArray {
                definitions.forEach { definition ->
                    val names = modes[definition.id].orEmpty()
                        .map { value -> value.mode?.takeIf(String::isNotBlank)?.let { "$it.${definition.name}" } }
                        .ifEmpty { listOf(null) }
                        .map { it ?: definition.name }
                        .distinct()
                    names.forEach { name -> add(token(definition, name, designSystemId)) }
                }
            },
        )
    }

    private fun token(definition: ExportedDefinition, name: String, designSystemId: UUID) = buildJsonObject {
        put("id", definition.id.toString())
        put("designSystemId", designSystemId.toString())
        put("name", name)
        put("type", definition.type)
        put("displayName", definition.displayName ?: definition.name)
        put("description", definition.description.orEmpty())
        put("enabled", definition.enabled)
        put("tags", JsonArray(name.split(".").map(::JsonPrimitive)))
        put("createdAt", definition.createdAt.toString())
        put("updatedAt", definition.updatedAt.toString())
    }

    /** Файлы значений `<platform>/<platform>_<type>.json` только для типов и платформ со значениями. */
    private fun valueFiles(
        tenant: ExportedTenant,
        definitions: Map<UUID, ExportedDefinition>,
    ): List<Pair<String, JsonObject>> = tenant.values
        .mapNotNull { value -> definitions[value.tokenId]?.let { value to it } }
        .groupBy { (value, definition) -> value.platform to definition.type }
        .entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))
        .map { (coordinate, values) ->
            val (platform, type) = coordinate
            "$platform/${platform}_$type.json" to JsonObject(
                values.associate { (value, definition) -> key(value, definition) to value.file }.toSortedMap(),
            )
        }

    /** `tenant.json`: описание, профиль цвета, палитра, признаки и отличающаяся хранимая форма. */
    private fun details(tenant: ExportedTenant, definitions: Map<UUID, ExportedDefinition>): JsonObject {
        val values = tenant.values.mapNotNull { value -> definitions[value.tokenId]?.let { value to key(value, it) } }
        return buildJsonObject {
            put("description", tenant.description)
            put("colorConfiguration", tenant.colorConfiguration)
            tenant.palette?.let { put("palette", it) }
            put(
                "flags",
                buildJsonObject {
                    values.groupBy { it.first.platform }.toSortedMap().forEach { (platform, items) ->
                        val overridden = items.filter { it.first.overridden }.map { it.second }.sorted()
                        val detached = items.filter { it.first.detached }.map { it.second }.sorted()
                        if (overridden.isNotEmpty() || detached.isNotEmpty()) {
                            put(
                                platform,
                                buildJsonObject {
                                    if (overridden.isNotEmpty()) put("overridden", strings(overridden))
                                    if (detached.isNotEmpty()) put("detached", strings(detached))
                                },
                            )
                        }
                    }
                },
            )
            put(
                "stored",
                buildJsonObject {
                    values.filter { it.first.stored != null }.groupBy { it.first.platform }.toSortedMap()
                        .forEach { (platform, items) ->
                            put(
                                platform,
                                JsonObject(
                                    items.associate { (value, key) -> key to requireNotNull(value.stored) }
                                        .toSortedMap(),
                                ),
                            )
                        }
                },
            )
        }
    }

    private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    private fun key(value: ExportedValue, definition: ExportedDefinition) =
        value.mode?.takeIf(String::isNotBlank)?.let { "$it.${definition.name}" } ?: definition.name

    companion object {
        private const val ROOT_PALETTE = "palette.json"
        private val reserved = setOf(".", "..", ROOT_PALETTE)

        /**
         * Имена папок тем по правилу `TenantDirectoryNormalizer` из `theme fetch`; `.`, `..` и `palette.json`, как и
         * пустой результат, заменяются идентификатором темы.
         */
        fun directories(tenants: List<ExportedTenant>): List<Pair<ExportedTenant, String>> {
            val bases = tenants.associateWith { tenant ->
                tenant.name.trim().lowercase()
                    .replace(Regex("[^a-z0-9._-]"), "_")
                    .replace(Regex("_+"), "_")
                    .trim('_')
                    .takeUnless { it.isBlank() || it in reserved }
                    ?: tenant.id.toString()
            }
            val duplicated = bases.values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            return tenants.map { tenant ->
                val base = bases.getValue(tenant)
                tenant to if (base in duplicated) "${base}_${tenant.id.toString().take(8)}" else base
            }
        }
    }
}
