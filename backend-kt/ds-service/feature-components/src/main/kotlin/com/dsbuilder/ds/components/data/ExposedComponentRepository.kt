package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.ComponentRepository
import com.dsbuilder.ds.components.domain.Component
import com.dsbuilder.ds.components.domain.ComponentDependencyGraph
import com.dsbuilder.ds.components.domain.ComponentPropertySummary
import com.dsbuilder.ds.components.domain.ComponentVariationSummary
import com.dsbuilder.ds.components.domain.PropertyStateSupport
import com.dsbuilder.ds.core.domain.ProjectId
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertReturning
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.updateReturning
import java.time.Instant
import java.util.UUID

/** Exposed component repository with ownership resolved through design-system links. */
class ExposedComponentRepository : ComponentRepository {
    override suspend fun listAccessible(projectId: ProjectId, systemAdmin: Boolean): List<Component> {
        val ids = ComponentOwnership.catalogComponentIds(projectId, systemAdmin)
        if (ids.isEmpty()) return emptyList()
        return ComponentsTable.selectAll().where { ComponentsTable.id inList ids }.map(::component)
    }

    override suspend fun findAccessible(projectId: ProjectId, systemAdmin: Boolean, id: UUID): Component? {
        if (id !in ComponentOwnership.readableComponentIds(projectId, systemAdmin)) return null
        return ComponentsTable.selectAll().where { ComponentsTable.id eq id }.singleOrNull()?.let(::component)
    }

    override suspend fun createGlobal(command: ComponentRepository.Create): Component =
        StableComponentsTable.insertReturning {
            it[name] = command.name
            it[platform] = requireNotNull(ComponentPlatformDb.fromWire(command.platform))
            it[description] = command.description
        }.single().let { component(it, StableComponentsTable) }

    override suspend fun updateAccessible(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
        command: ComponentRepository.Update,
    ): Component? {
        if (id !in ComponentOwnership.writableComponentIds(projectId, systemAdmin)) return null
        return StableComponentsTable.updateReturning(where = { StableComponentsTable.id eq id }) {
            command.name?.let { value -> it[name] = value }
            if (command.descriptionPresent) it[description] = command.description
            it[updatedAt] = Instant.now()
        }.singleOrNull()?.let { component(it, StableComponentsTable) }
    }

    override suspend fun deleteAccessible(projectId: ProjectId, systemAdmin: Boolean, id: UUID): Boolean {
        if (id !in ComponentOwnership.writableComponentIds(projectId, systemAdmin)) return false
        return StableComponentsTable.deleteWhere { StableComponentsTable.id eq id } > 0
    }

    override suspend fun variations(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
        designSystemId: UUID?,
    ): List<ComponentVariationSummary>? {
        if (id !in ComponentOwnership.readableComponentIds(projectId, systemAdmin)) return null
        return VariationsTable.selectAll().where {
            (VariationsTable.componentId eq id) and
                ComponentOwnership.readableDesignSystem(VariationsTable.designSystemId, projectId, systemAdmin) and
                (designSystemId?.let { VariationsTable.designSystemId eq it } ?: Op.TRUE)
        }.map(::variation)
    }

    override suspend fun properties(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
    ): List<ComponentPropertySummary>? {
        if (id !in ComponentOwnership.readableComponentIds(projectId, systemAdmin)) return null
        return PropertyStateSupportStore.attach(
            PropertiesTable.selectAll().where { PropertiesTable.componentId eq id }.map(::property),
        )
    }

    override suspend fun dependencies(
        projectId: ProjectId,
        systemAdmin: Boolean,
        id: UUID,
    ): ComponentDependencyGraph? {
        val readable = ComponentOwnership.readableComponentIds(projectId, systemAdmin)
        if (id !in readable) return null
        val asParent = SelectedComponentDependenciesTable.selectAll().where {
            (SelectedComponentDependenciesTable.parentId eq id) and
                (SelectedComponentDependenciesTable.childId inList readable)
        }.mapNotNull { row ->
            findComponent(row[SelectedComponentDependenciesTable.childId])?.let { child ->
                ComponentDependencyGraph.WithChild(selectedComponentDependency(row), child)
            }
        }
        val asChild = SelectedComponentDependenciesTable.selectAll().where {
            (SelectedComponentDependenciesTable.childId eq id) and
                (SelectedComponentDependenciesTable.parentId inList readable)
        }.mapNotNull { row ->
            findComponent(row[SelectedComponentDependenciesTable.parentId])?.let { parent ->
                ComponentDependencyGraph.WithParent(selectedComponentDependency(row), parent)
            }
        }
        return ComponentDependencyGraph(asParent, asChild)
    }
}

internal fun component(row: ResultRow) = component(row, ComponentsTable)

internal fun component(row: ResultRow, table: ComponentCatalogTable) = Component(
    row[table.id],
    row[table.name],
    row[table.platform].wireValue,
    row[table.description],
    row[table.createdAt],
    row[table.updatedAt],
)

private fun findComponent(id: UUID): Component? = ComponentsTable.selectAll()
    .where { ComponentsTable.id eq id }
    .singleOrNull()
    ?.let(::component)

private fun variation(row: ResultRow) = ComponentVariationSummary(
    row[VariationsTable.id],
    row[VariationsTable.componentId],
    row[VariationsTable.designSystemId],
    row[VariationsTable.name],
    row[VariationsTable.description],
    row[VariationsTable.createdAt],
    row[VariationsTable.updatedAt],
)

private fun property(row: ResultRow) = ComponentPropertySummary(
    row[PropertiesTable.id],
    row[PropertiesTable.componentId],
    row[PropertiesTable.name],
    row[PropertiesTable.type].wireValue,
    row[PropertiesTable.defaultValue],
    row[PropertiesTable.description],
    row[PropertiesTable.createdAt],
    row[PropertiesTable.updatedAt],
    row[PropertiesTable.stateCombinations]?.let { PropertyStateSupport(emptyList(), it) },
    row[PropertiesTable.enumValues],
)
