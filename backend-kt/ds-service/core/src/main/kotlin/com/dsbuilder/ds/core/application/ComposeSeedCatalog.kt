package com.dsbuilder.ds.core.application

import java.util.UUID

/** Выбор кандидатов до пробного импорта. */
interface ComposeSeedCatalog {
    /** Страница после последней проверенной записи. */
    fun page(after: UUID?): DsResult<ComposeSeedPage>
}
