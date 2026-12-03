package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.ImportedTokenDefinition

/** Разобранный архив без инфраструктурных типов и серверных UUID значений. */
data class ParsedThemeArchive(
    /** Имя системы из meta.json. */
    val name: String,
    /** Окончательные объявления архива. */
    val definitions: List<ImportedTokenDefinition>,
    /** Координаты и значения поддерживаемых платформ. */
    val values: List<ImportedTokenValue>,
)
