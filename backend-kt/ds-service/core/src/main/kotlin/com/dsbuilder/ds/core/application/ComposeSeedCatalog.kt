package com.dsbuilder.ds.core.application

import java.util.UUID

/** Выбор кандидатов до пробного импорта. */
interface ComposeSeedCatalog {
    /** Занимает место для одного пробного импорта до конца текущей транзакции. */
    fun tryStartProbe(): Boolean

    /** Страница после последней проверенной записи. */
    fun page(after: UUID?): DsResult<ComposeSeedPage>
}
