package com.dsbuilder.frontend.feature.theme.domain

/** Цветовое пространство базовой палитры: HEX — палитра токенов и тем, OKLCH — палитра дизайнеров. */
public enum class PaletteColorSpace(
    /** Значение в `.sdds/config.json`, флаге `--color-space` и параметре `colorSpace` каталога. */
    public val wireValue: String,
) {
    HEX("hex"),
    OKLCH("oklch"),
    ;

    internal companion object {
        /** Префикс значения OKLCH-палитры в ответе каталога. */
        const val OKLCH_VALUE_PREFIX: String = "oklch("

        /** Разбирает значение; неизвестное даёт `null`. */
        fun fromWire(value: String): PaletteColorSpace? = entries.firstOrNull { it.wireValue == value }

        /** Ошибка неизвестного значения: называет его и допустимые варианты. */
        fun unknownMessage(value: String): String =
            "Error: Unknown palette color space `$value`. Use one of: ${entries.joinToString { it.wireValue }}."
    }
}
