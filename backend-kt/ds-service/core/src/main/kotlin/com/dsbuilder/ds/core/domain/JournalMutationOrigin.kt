package com.dsbuilder.ds.core.domain

import java.util.UUID

/** Исходное поле цветовой команды до пересчёта связанных значений. */
data class JournalMutationOrigin(
    /** Определение токена, включая подтему и состояние. */
    val tokenId: UUID,
    /** Тема исходной правки. */
    val tenantId: UUID,
    /** Платформа исходного поля. */
    val platform: String,
    /** Режим темы исходного поля. */
    val mode: String,
)
