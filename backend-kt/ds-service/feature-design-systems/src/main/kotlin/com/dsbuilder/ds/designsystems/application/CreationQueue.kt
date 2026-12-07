package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.DsRequestContext
import java.util.UUID

/** Короткие транзакции очереди и фиксация результата внутри транзакции создания. */
interface CreationQueue {
    /** Регистрирует команду или возвращает существующую запись. */
    fun enqueue(
        context: DsRequestContext,
        command: CreateDesignSystem,
        key: String,
        hash: String,
        channel: String,
        oauthClient: String?,
    ): CreationOperation

    /** Ищет операцию по проекту и инициатору. */
    fun find(id: UUID, project: String, actor: String): CreationOperation?

    /** Захватывает доступную операцию на ограниченное время. */
    fun claim(owner: UUID): CreationOperation?

    /** Проверяет аренду и занимает место для импорта внутри транзакции. */
    fun lock(id: UUID, owner: UUID): Boolean

    /** Закрепляет кандидата под арендой до начала импорта. */
    fun selectCandidate(id: UUID, owner: UUID, candidate: UUID, web: Boolean = false)

    /** Сохраняет прогресс после отката несовместимого кандидата. */
    fun advance(id: UUID, owner: UUID, after: UUID, diagnostic: String, web: Boolean = false)

    /** Фиксирует окончательный результат под текущей арендой. */
    fun finish(id: UUID, owner: UUID, status: Int, body: String)
}
