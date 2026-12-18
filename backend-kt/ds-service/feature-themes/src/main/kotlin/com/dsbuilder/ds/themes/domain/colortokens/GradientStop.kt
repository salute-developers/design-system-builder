package com.dsbuilder.ds.themes.domain.colortokens

/** Стоп web-градиента: цвет и позиция в процентах от −1000 до 1000; за пределами 0–100 — стоп за краем линии. */
data class GradientStop(
    /** Цвет стопа. */
    val color: StopColor,
    /** Позиция в процентах. */
    val position: Double,
)
