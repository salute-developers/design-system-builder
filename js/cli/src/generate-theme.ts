import { rm } from 'node:fs/promises';

import { generateThemeSet } from './generator/themeBuilder/index.ts';
import { breakpointTag } from './generator/themeBuilder/types/constants.ts';
import type { Breakpoint } from './generator/themeBuilder/types/constants.ts';
import type { Palette, ThemeSetSource, ThemeSource } from './theme-source.ts';

/** Раскрывает ссылку на локальную палитру в цвет, понятный генератору. */
function resolvePaletteColor(value: string, palette: Palette): string {
    const match = value.match(/^\[([^.]+)\.([^.]+)\.([^\]]+)\](?:\[([^\]]+)\])?$/);
    if (!match) {
        return value;
    }
    const [, , colorName, shade, opacity] = match;
    const color = palette[colorName]?.[shade];
    if (!color) {
        throw new Error(`Color ${value} is missing from the local palette.`);
    }
    if (!opacity) {
        return color;
    }
    const alpha = Math.round(Number(opacity) * 255)
        .toString(16)
        .padStart(2, '0')
        .toUpperCase();
    return `${color.slice(0, 7)}${alpha}`;
}

/** Преобразует только ссылки на палитру; исходные данные для meta.js и variations.js не изменяет. */
export function toGeneratorThemeSource(source: ThemeSource, palette: Palette) {
    const color = Object.fromEntries(
        Object.entries(source.variations.color as Record<string, string>).map(([name, value]) => [
            name,
            resolvePaletteColor(value, palette),
        ]),
    );
    return { meta: source.meta, variations: { ...source.variations, color } };
}

/**
 * Проверяет заданные в config экраны на данных темы с включёнными стилями типографики:
 * - у каждого экрана есть стили;
 * - набор стилей каждого экрана совпадает с набором первого: по первому строятся основа `:root` и JS-ссылки, а
 *   `font-size`, `font-weight` и `line-height` задаются только в блоке экрана;
 * - у каждого стиля описанного экрана есть значение в `web_typography.json`, иначе в CSS попал бы JS-экспорт.
 * Стили сравниваются по имени токена без экрана. Тема без включённой типографики не проверяется.
 */
export function assertBreakpointStyles(theme: ThemeSource, breakpoints: Breakpoint[]) {
    const tokens = new Map<string, Map<string, string>>();
    for (const token of theme.meta.tokens) {
        if (token.type !== 'typography' || !token.enabled) continue;
        const [, ...style] = token.name.split('.');
        const tag = token.tags[0];
        tokens.set(tag, (tokens.get(tag) ?? new Map()).set(style.join('.'), token.name));
    }
    if (tokens.size === 0) return;

    const themeName = theme.meta.name;
    const values = (theme.variations.typography ?? {}) as Record<string, unknown>;
    const first = breakpoints[0].name;
    const firstStyles = tokens.get(breakpointTag(first)) ?? new Map<string, string>();
    for (const { name } of breakpoints) {
        const tag = breakpointTag(name);
        const screenStyles = tokens.get(tag);
        if (!screenStyles) {
            throw new Error(
                `Breakpoint "${name}" has no typography styles with tag "${tag}" in theme "${themeName}". ` +
                    'Check the breakpoint name in config.json or add the styles to the theme data.',
            );
        }
        const extra = [...screenStyles.keys()].find((style) => !firstStyles.has(style));
        if (extra !== undefined) {
            throw new Error(
                `Typography style "${extra}" of breakpoint "${name}" is missing in the first breakpoint "${first}" of theme "${themeName}".`,
            );
        }
        const absent = [...firstStyles.keys()].find((style) => !screenStyles.has(style));
        if (absent !== undefined) {
            throw new Error(
                `Typography style "${absent}" of the first breakpoint "${first}" is missing in breakpoint "${name}" of theme "${themeName}".`,
            );
        }
        // Значение проверяется так же, как его читает генератор: по истинности.
        const withoutValue = [...screenStyles.values()].find(
            (tokenName) => !(Object.hasOwn(values, tokenName) && values[tokenName]),
        );
        if (withoutValue !== undefined) {
            throw new Error(`Typography token "${withoutValue}" of theme "${themeName}" has no web value.`);
        }
    }
}

/**
 * Очищает прежний результат и вызывает генератор с локальными данными всех тем,
 * без загрузки темы. Ссылки на палитру раскрываются и типографика заданных в config экранов проверяется
 * (`assertBreakpointStyles`) до очистки: ошибка в данных не стирает результат. Без `breakpoints` в config
 * типографика не проверяется и вывод прежний.
 */
export async function generateThemes(source: ThemeSetSource, outputDirectory: string) {
    const themeSources = source.themes.map((theme) => toGeneratorThemeSource(theme, source.palette));
    if (source.breakpoints) {
        for (const theme of source.themes) assertBreakpointStyles(theme, source.breakpoints);
    }
    await rm(outputDirectory, { recursive: true, force: true });
    await generateThemeSet(themeSources, outputDirectory, {
        defaultThemeName: source.defaultThemeName,
        breakpoints: source.breakpoints,
    });
}
