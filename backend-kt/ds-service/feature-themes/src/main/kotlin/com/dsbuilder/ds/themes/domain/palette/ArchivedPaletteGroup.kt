package com.dsbuilder.ds.themes.domain.palette

/** Группа палитры архива. */
data class ArchivedPaletteGroup(
    /** Вид группы. */
    val kind: PaletteGroupKind,
    /** Ключ системной группы; у пользовательской — `null`. */
    val systemKey: SystemPaletteGroup?,
    /** Подпись группы, уникальная в теме без учёта регистра. */
    val label: String,
    /** Растяжки группы. */
    val ramps: List<ArchivedPaletteRamp>,
)
