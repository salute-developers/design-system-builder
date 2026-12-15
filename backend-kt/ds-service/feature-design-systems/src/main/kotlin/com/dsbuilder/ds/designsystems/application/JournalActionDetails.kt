package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.designsystems.domain.DraftChange

/** Страница предметных участников действия на выбранном снимке. */
data class JournalActionDetails(
    /** Идентификатор действия из списка. */
    val actionId: String,
    /** Снимок списка и подробностей. */
    val snapshot: String,
    /** Видимые предметные изменения текущей страницы. */
    val items: List<DraftChange>,
    /** Редакция всей группы для её атомарной отмены. */
    val fingerprint: String?,
    /** Продолжение состава группы. */
    val nextCursor: String?,
)
