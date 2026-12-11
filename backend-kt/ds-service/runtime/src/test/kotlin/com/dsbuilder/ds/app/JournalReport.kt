package com.dsbuilder.ds.app

import java.io.File
import java.nio.file.Files

/** Создаёт каталог диагностических отчётов журнала внутри сборки runtime на любой ОС. */
internal fun journalReport(name: String): File = File("build/reports/journal", name).also {
    Files.createDirectories(it.toPath().parent)
}
