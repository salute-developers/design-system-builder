package com.dsbuilder.ds.themes.application.colortokens

import com.dsbuilder.ds.themes.domain.ThemeTokenMode
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import java.util.UUID

/** Исходная цель изменения семейства, отличная от вычисленных последствий. */
data class ColorTokenEditOrigin(
    /** Определение исходного поля. */
    val tokenId: UUID,
    /** Платформа исходного поля. */
    val platform: ThemeTokenPlatform,
    /** Режим исходного поля. */
    val mode: ThemeTokenMode,
)
