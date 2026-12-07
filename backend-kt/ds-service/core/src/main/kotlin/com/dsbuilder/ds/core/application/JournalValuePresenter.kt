package com.dsbuilder.ds.core.application

import com.dsbuilder.ds.core.domain.JournalValuePresentation
import kotlinx.serialization.json.JsonObject

/** Предметная фича определяет параметры своих значений без зависимости журнала от её моделей. */
fun interface JournalValuePresenter {
    /** null сохраняет общее представление значений. */
    fun present(
        tokenType: String?,
        previous: JsonObject?,
        current: JsonObject?,
    ): JournalValuePresentation?
}
