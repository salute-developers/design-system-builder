package com.dsbuilder.ds.designsystems.application

/** Записывает архив дизайн-системы в раскладке `theme fetch`. */
fun interface ThemeArchiveWriter {
    /** ZIP архива с размерами для проверки лимитов импорта. */
    fun write(archive: DesignSystemArchive): WrittenArchive
}
