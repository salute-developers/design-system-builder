import { definedEntries } from './style';
import type { TypographyField, TypographyStyleChange } from './types';

/** Тексты ошибок прототипа SDDS Portal; правило веса — шаг 100, как на сервере. */
export const TYPOGRAPHY_MESSAGES = {
    size: 'Размер и межстрочный интервал должны быть положительными числами.',
    letterSpacing: 'Letter spacing должен быть в диапазоне от -0.2em до 1em.',
    weight: 'Вес шрифта должен быть числом от 100 до 900 с шагом 100.',
    lineHeightBelowSize: 'Высота строки меньше размера шрифта.',
} as const;

/** Предупреждение Figma: высота строки меньше размера шрифта. Значение допустимо и сохраняется. */
export const lineHeightWarning = (sizePx: number, lineHeightPx: number) =>
    lineHeightPx > 0 && lineHeightPx < sizePx ? TYPOGRAPHY_MESSAGES.lineHeightBelowSize : null;

/** Первое нарушение правил значения стиля: поле и текст; `null` — правка допустима. */
export const validateChange = (change: TypographyStyleChange): { field: TypographyField; message: string } | null => {
    for (const field of ['size', 'lineHeight'] as const) {
        const value = change[field];
        if (value !== undefined && !(value > 0)) return { field, message: TYPOGRAPHY_MESSAGES.size };
    }
    if (change.letterSpacing !== undefined && !(change.letterSpacing >= -0.2 && change.letterSpacing <= 1))
        return { field: 'letterSpacing', message: TYPOGRAPHY_MESSAGES.letterSpacing };
    const weight = definedEntries(change.weights).find(
        ([, value]) => !Number.isInteger(value) || value < 100 || value > 900 || value % 100 !== 0,
    );
    if (weight) return { field: `weights.${weight[0]}`, message: TYPOGRAPHY_MESSAGES.weight };
    return null;
};
