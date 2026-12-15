package com.dsbuilder.ds.components.application

/** Подтверждает закрытие PR для очистки. Отсутствие подтверждения сохраняет сборку. */
fun interface PreviewPullRequestStatus {
    /** Возвращает номера PR, закрытие которых подтвердил GitHub. */
    suspend fun closed(numbers: Set<Int>): Set<Int>
}
