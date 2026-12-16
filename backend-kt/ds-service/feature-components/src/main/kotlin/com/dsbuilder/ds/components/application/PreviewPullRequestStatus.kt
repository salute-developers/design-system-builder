package com.dsbuilder.ds.components.application

/** Передаёт очистке только подтверждённые закрытия PR. */
fun interface PreviewPullRequestStatus {
    /** Обработчик может выполниться после ответа издателю. */
    suspend fun check(numbers: Set<Int>, onClosed: suspend (Set<Int>) -> Unit)
}
