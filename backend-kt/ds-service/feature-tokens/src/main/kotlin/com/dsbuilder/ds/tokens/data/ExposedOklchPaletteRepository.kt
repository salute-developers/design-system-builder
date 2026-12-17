package com.dsbuilder.ds.tokens.data

import com.dsbuilder.ds.tokens.application.OklchPaletteRepository
import com.dsbuilder.ds.tokens.domain.PaletteEntry
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.selectAll

/** Exposed repository for the designers' OKLCH palette. */
class ExposedOklchPaletteRepository : OklchPaletteRepository {
    override suspend fun list(): List<PaletteEntry> = PaletteOklchTable
        .selectAll()
        .orderBy(PaletteOklchTable.position to SortOrder.ASC)
        .map { row ->
            PaletteEntry(
                id = row[PaletteOklchTable.id],
                type = row[PaletteOklchTable.type],
                shade = row[PaletteOklchTable.shade],
                saturation = row[PaletteOklchTable.saturation],
                value = row[PaletteOklchTable.value],
                createdAt = row[PaletteOklchTable.createdAt],
                updatedAt = row[PaletteOklchTable.updatedAt],
            )
        }
}
