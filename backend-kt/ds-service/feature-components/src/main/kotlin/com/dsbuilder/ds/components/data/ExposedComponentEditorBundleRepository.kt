package com.dsbuilder.ds.components.data

import com.dsbuilder.ds.components.application.AppearanceRepository
import com.dsbuilder.ds.components.application.ComponentConfigRepository
import com.dsbuilder.ds.components.application.ComponentEditorBundleRepository
import com.dsbuilder.ds.components.application.ComponentEditorBundleRepository.LoadAttempt
import com.dsbuilder.ds.components.application.ComponentModelRepository
import com.dsbuilder.ds.components.application.ComponentRepository
import com.dsbuilder.ds.components.application.ComponentWebAdapterRepository
import com.dsbuilder.ds.components.application.ExportComponentConfig
import com.dsbuilder.ds.components.application.StyleRepository
import com.dsbuilder.ds.components.domain.Appearance
import com.dsbuilder.ds.components.domain.Component
import com.dsbuilder.ds.components.domain.ComponentConfigPackage
import com.dsbuilder.ds.components.domain.ComponentEditorBundle
import com.dsbuilder.ds.components.domain.ComponentEditorPlatform
import com.dsbuilder.ds.components.domain.ComponentState
import com.dsbuilder.ds.components.domain.StateNames
import com.dsbuilder.ds.core.data.selectedVersionBelongsTo
import com.dsbuilder.ds.core.domain.ProjectId
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/**
 * Собирает пакет компонента для редактора из тех же запросов, что и списочные маршруты, с фильтрами
 * по компоненту, его свойствам и дизайн-системе.
 *
 * Работает внутри одной read-only транзакции сценария: таблицы, разрешаемые по версии, читаются
 * из выбранной версии, остальные — так же, как у списочных маршрутов.
 */
@Suppress("LongParameterList")
class ExposedComponentEditorBundleRepository(
    private val components: ComponentRepository,
    private val appearances: AppearanceRepository,
    private val model: ComponentModelRepository,
    private val styles: StyleRepository,
    private val configs: ComponentConfigRepository,
    private val webAdapter: ComponentWebAdapterRepository,
) : ComponentEditorBundleRepository {
    @Suppress("ReturnCount")
    override suspend fun load(
        projectId: ProjectId,
        systemAdmin: Boolean,
        designSystemId: UUID,
        componentId: UUID,
        platform: ComponentEditorPlatform,
    ): LoadAttempt {
        val readable = ComponentOwnership.canReadDesignSystem(projectId, systemAdmin, designSystemId)
        if (!readable || !selectedVersionBelongsTo(designSystemId)) return LoadAttempt.NotFound
        val component = components.findAccessible(projectId, systemAdmin, componentId) ?: return LoadAttempt.NotFound
        if (component.platform != platform.wireValue) return LoadAttempt.NotFound
        if (componentId !in linkedComponentIds(designSystemId, listOf(componentId))) return LoadAttempt.NotFound

        val names = listOf(camelToKebab(component.name))
        val query = ExportComponentConfig(designSystemId, platform.wireValue, names, null, editorIds = true)
        val export = when (val attempt = configs.export(projectId, systemAdmin, query)) {
            is ComponentConfigRepository.ExportAttempt.Conflict -> null
            is ComponentConfigRepository.ExportAttempt.Success -> attempt.value
            ComponentConfigRepository.ExportAttempt.NotFound -> return LoadAttempt.NotFound
            is ComponentConfigRepository.ExportAttempt.Failed -> return LoadAttempt.Failed(attempt.reason)
        }
        val properties = components.properties(projectId, systemAdmin, componentId).orEmpty()
        val propertyIds = properties.map { it.id }
        val web = platform == ComponentEditorPlatform.WEB
        val graph = components.dependencies(projectId, systemAdmin, componentId)
        val asParent = graph?.asParent.orEmpty()
        val asChild = graph?.asChild.orEmpty()
        val dependencies = (asParent.map { it.dependency } + asChild.map { it.dependency }).distinctBy { it.id }
        val others = (asParent.map { it.child } + asChild.map { it.parent }).distinctBy { it.id }
        val selectedAppearances = appearances.listByComponent(
            projectId,
            systemAdmin,
            designSystemId,
            componentId,
        ).orEmpty()
        val diagnostic = if (export != null) emptyList() else diagnosticConfigurations(component, selectedAppearances)
        return LoadAttempt.Success(
            ComponentEditorBundle(
                component = component,
                appearances = selectedAppearances,
                editorConfigurations = diagnostic,
                export = export,
                exportConflict = export == null,
                properties = properties,
                platformParams = model.listPlatformParamsByProperties(projectId, systemAdmin, propertyIds),
                propertyVariations = model.listPropertyVariationsByProperties(projectId, systemAdmin, propertyIds),
                variations = components.variations(projectId, systemAdmin, componentId, designSystemId).orEmpty(),
                styles = styles.listByComponentAndDesignSystem(projectId, systemAdmin, componentId, designSystemId),
                webAdapter = if (web) {
                    webAdapter.loadComponent(projectId, systemAdmin, designSystemId, component.name)
                } else {
                    null
                },
                dependencies = dependencies,
                dependencyComponents = sameDesignSystemAndPlatform(others, designSystemId, platform),
                states = visibleStates(componentId, platform),
            ),
        )
    }

    /** Общие состояния и собственные состояния компонента без «теней» общих (см. [StateNames.visible]). */
    private fun visibleStates(componentId: UUID, platform: ComponentEditorPlatform): List<ComponentState> {
        val rows = ComponentStatesTable.selectAll().where {
            val scoped = ComponentStatesTable.componentId.isNull() or (ComponentStatesTable.componentId eq componentId)
            if (platform == ComponentEditorPlatform.COMPOSE) {
                scoped
            } else {
                scoped and (ComponentStatesTable.previewOnly eq false)
            }
        }.orderBy(ComponentStatesTable.createdAt to SortOrder.ASC, ComponentStatesTable.id to SortOrder.ASC).map {
            ComponentState(
                it[ComponentStatesTable.id],
                it[ComponentStatesTable.componentId],
                it[ComponentStatesTable.name],
                it[ComponentStatesTable.description],
                it[ComponentStatesTable.createdAt],
                it[ComponentStatesTable.updatedAt],
            )
        }
        return StateNames.visible(componentId, rows) { StateNames.Scoped(it.componentId, it.name) }
    }
    private fun diagnosticConfigurations(component: Component, appearances: List<Appearance>) =
        appearances.map { appearance ->
            ComponentConfigPackage.Entry(
                camelToKebab(component.name),
                appearance.name ?: "default",
                ComponentConfigBuilder().build(
                    ConfigAppearance(
                        appearance.id,
                        appearance.designSystemId,
                        component.id,
                        component.name,
                        appearance.name,
                    ),
                    exported = false,
                    underived = linkedSetOf(),
                ),
            )
        }

    /** Компоненты по другую сторону связей, привязанные к дизайн-системе и имеющие ту же платформу. */
    private fun sameDesignSystemAndPlatform(
        others: List<Component>,
        designSystemId: UUID,
        platform: ComponentEditorPlatform,
    ): List<Component> {
        val candidates = others.filter { it.platform == platform.wireValue }
        if (candidates.isEmpty()) return emptyList()
        val linked = linkedComponentIds(designSystemId, candidates.map { it.id })
        return candidates.filter { it.id in linked }
    }

    /** Те из [componentIds], что привязаны к дизайн-системе в выбранной версии. */
    private fun linkedComponentIds(designSystemId: UUID, componentIds: List<UUID>): Set<UUID> =
        DesignSystemComponentsTable.select(DesignSystemComponentsTable.componentId).where {
            (DesignSystemComponentsTable.designSystemId eq designSystemId) and
                (DesignSystemComponentsTable.componentId inList componentIds)
        }.mapTo(mutableSetOf()) { it[DesignSystemComponentsTable.componentId] }
}
