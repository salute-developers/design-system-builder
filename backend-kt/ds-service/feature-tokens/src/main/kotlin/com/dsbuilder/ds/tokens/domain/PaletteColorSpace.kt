package com.dsbuilder.ds.tokens.domain

/** Цветовое пространство общей палитры: HEX — рабочая палитра токенов и тем, OKLCH — палитра дизайнеров. */
enum class PaletteColorSpace(/** Значение параметра `colorSpace`. */ val wireValue: String) {
    HEX("hex"),
    OKLCH("oklch"),
    ;

    companion object {
        /** Разбирает значение параметра; неизвестное значение даёт `null`. */
        fun fromWire(value: String?): PaletteColorSpace? = entries.firstOrNull { it.wireValue == value }
    }
}
