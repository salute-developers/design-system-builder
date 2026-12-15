package com.dsbuilder.ds.themes.application.typography

import com.dsbuilder.ds.themes.domain.ThemeTokenPlatform
import com.dsbuilder.ds.themes.domain.typography.TypographyVariant

/** Изменение стиля типографии; `null` — часть не меняется. */
data class UpdateTypographyStyle(
    /** Размер в px на экране токена. */
    val size: Double? = null,
    /** Высота строки в px на экране токена. */
    val lineHeight: Double? = null,
    /** Трекинг в em на экране токена. */
    val letterSpacing: Double? = null,
    /** Веса начертаний на всех экранах. */
    val weights: Map<TypographyVariant, Int> = emptyMap(),
    /** Семейство шрифта на всех экранах: имя токена `fontFamily`. */
    val fontFamily: String? = null,
    /**
     * Единственная изменяемая платформа: `web`, `ios` или `android`. С ней размеры и веса пишутся только в неё.
     * Без неё и без [allPlatforms] сохраняется прежняя правка веба и полей, не переопределённых платформами.
     */
    val platform: ThemeTokenPlatform? = null,
    /** Базовые редакции значений; значение без элемента сравнивается с базовой редакцией запроса. */
    val baseRevisions: List<TypographyBaseRevision> = emptyList(),
    /** Применить изменённые поля ко всем платформам, включая ранее отличавшиеся значения. */
    val allPlatforms: Boolean = false,
) {
    /** Запрос ничего не меняет. */
    val isEmpty: Boolean
        get() = size == null && lineHeight == null && letterSpacing == null && weights.isEmpty() && fontFamily == null
}
