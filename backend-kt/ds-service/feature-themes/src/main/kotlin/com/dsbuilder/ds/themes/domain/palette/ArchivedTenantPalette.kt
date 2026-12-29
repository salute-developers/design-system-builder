package com.dsbuilder.ds.themes.domain.palette

/**
 * Палитра темы в архиве дизайн-системы (`tenant.json.palette`) без идентификаторов: группы в порядке темы адресуются
 * по подписи, привязки токенов — по имени определения без режима.
 */
data class ArchivedTenantPalette(
    /** Копия шаблона: растяжка → ступень → `#RRGGBB`. */
    val template: Map<PaletteRampRef, Map<Int, String>>,
    /** Группы в порядке темы. */
    val groups: List<ArchivedPaletteGroup>,
    /** Явные привязки: имя определения в нижнем регистре → подпись группы. */
    val tokenGroups: Map<String, String>,
)
