package com.dsbuilder.ds.themes.domain.palette

/** Растяжка группы палитры архива. */
data class ArchivedPaletteRamp(
    /** Слот растяжки. */
    val slot: PaletteRampRef,
    /** Источник значений в копии шаблона. */
    val source: PaletteRampRef,
    /** Растяжка добавлена явно. */
    val added: Boolean,
    /** Происхождение значений. */
    val origin: PaletteRampOrigin,
    /** Опорная ступень перестройки. */
    val anchor: PaletteAnchor?,
    /** Правки ступеней. */
    val steps: Map<Int, String>,
)
