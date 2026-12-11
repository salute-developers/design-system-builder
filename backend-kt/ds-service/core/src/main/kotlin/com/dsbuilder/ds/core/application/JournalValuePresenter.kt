package com.dsbuilder.ds.core.application

import com.dsbuilder.ds.core.domain.JournalValuePresentation
import kotlinx.serialization.json.JsonObject

/** Предметная фича определяет параметры своих значений без зависимости журнала от её моделей. */
fun interface JournalValuePresenter {
    /** Достаточно value/palette_id/overridden/detached и platform/mode, без идентификаторов токена и темы. */
    val supportsCompactSummary: Boolean get() = false

    /** null сохраняет общее представление значений. */
    fun present(
        tokenType: String?,
        previous: JsonObject?,
        current: JsonObject?,
    ): JournalValuePresentation?
}
