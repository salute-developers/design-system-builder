package com.dsbuilder.ds.core.application

import java.util.UUID

/** Узкий отбор кандидатов; несовместимые политики и обработчики сохраняют прежний обход. */
interface JournalCandidateProjection {
    /** Тип сущности, подробности которой получит существующий обработчик. */
    val entityType: String

    /** Типы с изменениями, необходимые для применения проекции. */
    val requiredChangedTypes: Set<String>

    /** Разрешают ли все активные политики раннее исключение кандидатов. */
    fun supports(policies: List<DraftChangePolicy>): Boolean

    /** Передаёт ограниченные порции кандидатов в текущей транзакции без изменения данных. */
    fun visit(scope: JournalProjectionScope, consume: (List<UUID>) -> Unit)

    /** Подтверждает полную эквивалентность сводки политикам, отдельно от раннего исключения кандидатов. */
    fun supportsSummary(policies: List<DraftChangePolicy>): Boolean = false

    /** Сворачивает точные одинаковые отличия; false сохраняет общий путь без частичного результата. */
    fun visitSummary(scope: JournalProjectionScope, consume: (List<JournalSummaryChange>) -> Unit): Boolean = false

    /** Точные ID токенов видимых значений темы без загрузки снимков; null оставляет общий обход. */
    fun changedValueTokenIds(scope: JournalProjectionScope): Set<UUID>? = null

    /** Адресная порция участников одного пакета; null сохраняет общий предметный путь. */
    fun page(
        scope: JournalProjectionScope,
        actionId: UUID,
        tokenType: String?,
        afterId: UUID?,
        limit: Int,
    ): List<UUID>? = null
}
