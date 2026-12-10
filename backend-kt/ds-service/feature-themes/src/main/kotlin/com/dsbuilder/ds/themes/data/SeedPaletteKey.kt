package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.themes.domain.ThemePaletteType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/** Ступень глобальной палитры, на которую ссылается значение сида: тип, оттенок и насыщенность. */
internal data class SeedPaletteKey(val type: ThemePaletteType, val shade: String, val saturation: Int)

private data class SeedPaletteDefinition(val key: SeedPaletteKey, val value: String)

private val seedPaletteDefinitions: List<SeedPaletteDefinition> by lazy {
    val text = requireNotNull(
        SeedPaletteKey::class.java.classLoader.getResourceAsStream("dsbuilder/ds/seeds/token-initial-values.json"),
    ) {
        "Generated initial token values resource is missing"
    }.bufferedReader().use { it.readText() }
    Json.parseToJsonElement(text).jsonObject.getValue("palettes").jsonArray.map { element ->
        val value = element.jsonObject
        SeedPaletteDefinition(
            SeedPaletteKey(
                requireNotNull(ThemePaletteType.fromWire(value.getValue("type").jsonPrimitive.content)),
                value.getValue("shade").jsonPrimitive.content,
                value.getValue("saturation").jsonPrimitive.int,
            ),
            value.getValue("value").jsonPrimitive.content,
        )
    }
}

/**
 * Досоздаёт строки глобальной палитры из `palettes` ресурса `token-initial-values.json`, которых ещё нет, и возвращает
 * идентификаторы всех строк по ключу: по ним значения сида со ссылкой на палитру получают `palette_id`.
 */
internal fun ensureSeedPaletteRows(): Map<SeedPaletteKey, UUID> {
    val keyOf = { row: org.jetbrains.exposed.v1.core.ResultRow ->
        SeedPaletteKey(row[ThemePaletteTable.type], row[ThemePaletteTable.shade], row[ThemePaletteTable.saturation])
    }
    val existing = ThemePaletteTable.selectAll().associate { keyOf(it) to it[ThemePaletteTable.id] }
    val missing = seedPaletteDefinitions.filter { definition -> definition.key !in existing }
    missing.chunked(250).forEach { batch ->
        ThemePaletteTable.batchInsert(batch, shouldReturnGeneratedValues = false) { definition ->
            this[ThemePaletteTable.id] = UUID.randomUUID()
            this[ThemePaletteTable.type] = definition.key.type
            this[ThemePaletteTable.shade] = definition.key.shade
            this[ThemePaletteTable.saturation] = definition.key.saturation
            this[ThemePaletteTable.value] = definition.value
        }
    }
    return if (missing.isEmpty()) {
        existing
    } else {
        ThemePaletteTable.selectAll().associate {
            keyOf(it) to it[ThemePaletteTable.id]
        }
    }
}
