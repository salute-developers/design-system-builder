package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.domain.ProjectId
import com.dsbuilder.ds.designsystems.domain.DesignSystemId

/** Оповещает шлюз о зафиксированной публикации. Ошибки шлюза не влияют на результат публикации. */
fun interface DesignSystemPublicationSync {
    /** Передаёт идентификаторы проекта и дизайн-системы. */
    suspend fun notifyPublished(projectId: ProjectId, systemId: DesignSystemId)
}
