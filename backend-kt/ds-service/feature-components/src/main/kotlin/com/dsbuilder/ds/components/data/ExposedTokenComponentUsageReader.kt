package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.core.application.TokenComponentUsageReader
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.anyFrom
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.inSubQuery
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.select
import java.util.UUID

/** Проверяет ссылки действующих инвариантов, вариаций и пересечений всех платформ без сборки конфигураций. */
class ExposedTokenComponentUsageReader : TokenComponentUsageReader {
    override suspend fun components(designSystemId: UUID, members: Map<String, UUID>): List<String> {
        if (members.isEmpty()) return emptyList()
        val ids = members.values.toTypedArray()
        val names = members.keys.flatMap { listOf(it, "light.$it", "dark.$it") }.toTypedArray()
        val colorProperties = PropertiesTable.select(PropertiesTable.id).where {
            PropertiesTable.type inList listOf(PropertyTypeDb.COLOR, PropertyTypeDb.VALUE)
        }

        fun Table.appearances(
            system: Column<UUID>,
            appearance: Column<UUID>,
            token: Column<UUID?>,
            property: Column<UUID>,
            nameMatches: Op<Boolean>,
        ) = select(appearance).where {
            (system eq designSystemId) and (
                (token eq anyFrom(ids)) or (token.isNull() and nameMatches and (property inSubQuery colorProperties))
                )
        }

        val invariant = InvariantPropertyValuesTable.run {
            appearances(this.designSystemId, appearanceId, tokenId, propertyId, value eq anyFrom(names))
        }
        val variation = VariationPropertyValuesTable.run {
            appearances(this.designSystemId, appearanceId, tokenId, propertyId, value eq anyFrom(names))
        }
        val combination = StyleCombinationsTable.run {
            appearances(this.designSystemId, appearanceId, tokenId, propertyId, value eq anyFrom(names))
        }
        val linked = DesignSystemComponentsTable.select(DesignSystemComponentsTable.componentId)
            .where { DesignSystemComponentsTable.designSystemId eq designSystemId }
        val appearances = ComponentAppearancesTable
        return appearances.innerJoin(ComponentsTable).select(ComponentsTable.name).withDistinct().where {
            (appearances.designSystemId eq designSystemId) and (appearances.componentId inSubQuery linked) and (
                (appearances.id inSubQuery invariant) or (appearances.id inSubQuery variation) or
                    (appearances.id inSubQuery combination)
                )
        }.orderBy(ComponentsTable.name).map { it[ComponentsTable.name] }
    }
}
