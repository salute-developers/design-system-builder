package com.dsbuilder.ds.tokens.application

import com.dsbuilder.ds.tokens.domain.PaletteEntry

/** Хранилище OKLCH-палитры дизайнеров. Только чтение: новая версия палитры приходит миграцией. */
interface OklchPaletteRepository {
    /** Строки палитры в порядке файла дизайнеров. */
    suspend fun list(): List<PaletteEntry>
}
