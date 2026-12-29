package com.dsbuilder.ds.themes.data

import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import com.dsbuilder.ds.core.data.lockDesignSystemMutation
import com.dsbuilder.ds.themes.application.ArchivedDefinitionWriter
import com.dsbuilder.ds.themes.application.TenantTokenValueInitializer
import com.dsbuilder.ds.themes.domain.ThemeTokenType
import org.jetbrains.exposed.v1.jdbc.insert
import java.time.Instant
import java.util.UUID

/** Exposed-запись определений архива: редакция черновика `/`, создание в журнале, значения во всех темах. */
internal class ExposedArchivedDefinitionWriter(
    private val initializer: TenantTokenValueInitializer,
) : ArchivedDefinitionWriter {
    override suspend fun lock(designSystemId: UUID) {
        lockDesignSystemMutation(designSystemId)
    }

    override suspend fun create(
        designSystemId: UUID,
        definitions: List<ImportedTokenDefinition>,
    ): Map<String, UUID> {
        if (definitions.isEmpty()) return emptyMap()
        val ids = definitions.sortedBy { it.name.lowercase() }.associate { definition ->
            val entity = UUID.randomUUID()
            ThemeTokensTable.insert {
                it[id] = entity
                it[ThemeTokensTable.designSystemId] = designSystemId
                it[createdAt] = Instant.now()
            }
            writeThemeTokenRevision(
                entity,
                designSystemId,
                ThemeTokenPayload(
                    definition.name,
                    requireNotNull(ThemeTokenType.fromWire(definition.type)),
                    definition.displayName ?: definition.name,
                    definition.description.orEmpty(),
                    definition.enabled,
                    groupId = null,
                    position = 0,
                ),
                setOf("/"),
            )
            definition.name.lowercase() to entity
        }
        registerTokenCreation(designSystemId, ids.values, null)
        preserveTokenCreation(designSystemId, ids.values)
        val tokenIds = ids.values.toSet()
        currentTenantRows(designSystemId = designSystemId).map { it[TenantsTable.id] }.sorted().forEach { tenant ->
            initializer.initializeTokens(tenant, designSystemId, tokenIds)
        }
        return ids
    }
}
