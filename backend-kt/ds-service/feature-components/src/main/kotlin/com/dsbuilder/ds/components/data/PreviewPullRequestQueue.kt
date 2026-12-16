package com.dsbuilder.ds.components.data

/** Один фоновый обработчик сохраняет очередь между публикациями, даже если набор PR изменился. */
internal class PreviewPullRequestQueue {
    private val pending = linkedSetOf<Int>()

    /** Новые PR встают за теми, которые не успели проверить в прошлый раз. */
    fun refresh(numbers: Set<Int>) {
        pending.retainAll(numbers)
        pending.addAll(numbers)
    }

    /** При исчерпании общего бюджета прерванный запрос останется первым в следующем проходе. */
    suspend fun checkNext(check: suspend (Int) -> Unit) {
        val number = pending.first()
        check(number)
        pending.remove(number)
        pending.add(number)
    }
}
