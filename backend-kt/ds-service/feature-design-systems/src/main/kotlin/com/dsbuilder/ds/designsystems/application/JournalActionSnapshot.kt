package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.designsystems.domain.JournalAction

/** Компактные действия и редакция их согласованного снимка. */
data class JournalActionSnapshot(
    /** Непрозрачная привязка к черновику и его редакции либо к публикации. */
    val snapshot: String,
    /** Действия в устойчивом порядке от новых к старым. */
    val actions: List<JournalAction>,
    /** Все видимые адреса имеют технические редакции и доступны для индексного продолжения. */
    val indexed: Boolean = false,
)
