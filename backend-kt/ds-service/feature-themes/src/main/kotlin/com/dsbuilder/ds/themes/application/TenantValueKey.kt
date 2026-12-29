package com.dsbuilder.ds.themes.application

import com.dsbuilder.ds.themes.domain.ThemeTokenMode
import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import java.util.UUID

/** Адрес значения темы: определение, платформа и режим. */
data class TenantValueKey(
    /** Определение. */
    val tokenId: UUID,
    /** Платформа. */
    val platform: ThemeTokenPlatform,
    /** Режим либо отсутствие режима. */
    val mode: ThemeTokenMode?,
)
