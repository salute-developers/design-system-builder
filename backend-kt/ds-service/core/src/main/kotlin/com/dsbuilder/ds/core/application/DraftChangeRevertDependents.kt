package com.dsbuilder.ds.core.application

import java.util.UUID

/**
 * Называет изменения черновика, без отмены которых нельзя отменить переданных участников.
 *
 * Обратная сторона [DraftChangeDependencyValidator], [DraftChangeHandler.canRemoveCreated] и внешних ключей без
 * каскада: отмена выбора журнала спрашивает реализации обо всех участниках шага до пробной отмены и добавляет
 * названные адреса в показанный пользователю состав. Реализация выполняется в транзакции отмены и только читает.
 */
fun interface DraftChangeRevertDependents {
    /**
     * Адреса (тип и идентификатор сущности) изменений черновика [draftId], которые нужно отменить вместе с
     * [entities]. Сами [entities] и адреса без отличия в черновике возвращать не обязательно: вызывающий их отсеет.
     */
    suspend fun required(
        designSystemId: UUID,
        draftId: UUID,
        entities: Collection<Pair<String, UUID>>,
    ): Set<Pair<String, UUID>>
}
