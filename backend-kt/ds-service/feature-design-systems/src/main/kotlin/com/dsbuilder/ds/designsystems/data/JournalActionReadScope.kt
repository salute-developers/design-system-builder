package com.dsbuilder.ds.designsystems.data

import java.util.UUID

/** Уже проверенная граница чтения действий. */
internal data class JournalActionReadScope(
    val owner: UUID,
    val boundary: UUID,
    val sequence: Long,
    val previous: Long,
    val snapshot: String,
)
