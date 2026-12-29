package com.dsbuilder.ds.designsystems.application

import com.dsbuilder.ds.core.application.ImportedTokenDefinition
import kotlinx.serialization.json.JsonObject

/** Тема архива: папка верхнего уровня с `meta.json` и необязательным `tenant.json`. */
data class ParsedArchiveTenant(
    /** Нормализованное имя темы из `meta.name`. */
    val name: String,
    /** Папка темы в архиве, для диагностики. */
    val directory: String,
    /** Описание из `tenant.json`. */
    val description: String?,
    /** Профиль цвета из `tenant.json` в форме `ColorConfigurationDto`; проверяет модуль тем. */
    val colorConfiguration: JsonObject?,
    /** Палитра темы из `tenant.json`; форму и ссылки проверяет модуль тем. */
    val palette: JsonObject?,
    /** Объявления `meta.json` этой папки по именам без режима. */
    val definitions: List<ImportedTokenDefinition>,
    /** Значения файлов этой папки. */
    val values: List<ImportedTokenValue>,
) {
    /** Путь `tenant.json` темы для диагностики. */
    val tenantFile: String get() = "$directory/tenant.json"
}
