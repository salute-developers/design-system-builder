package com.dsbuilder.ds.core.application

import java.util.UUID

/** Выбор кандидатов до пробного импорта. */
interface ComposeSeedCatalog {
    /** Занимает место для одного пробного импорта до конца текущей транзакции. */
    fun tryStartProbe(): Boolean

    /** Ожидает общего слота тяжёлого создания до конца синхронной транзакции. */
    fun awaitCreationSlot()

    /** Страница после последней проверенной записи. */
    fun page(after: UUID?, channel: String? = null): DsResult<ComposeSeedPage>

    /** Страница Web Core для подбора стартовых стилей. */
    fun webPage(after: UUID?, channel: String?): DsResult<ComposeSeedPage>
}
