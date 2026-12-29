import { ContrastRatioChecker } from 'contrast-ratio-checker';
import {
    type ThemeMode,
    extractColors,
    getHEXAColor,
    getHSLARawColor,
} from '@salutejs/plasma-tokens-utils';

import type { ColorFormats, FormulaMode, OperationKind } from '../types';
import { sectionToFormulaMap } from '../types/constants';
import { formulas } from './formulas';
import { inRange, roundTo } from './other';
import { restorePaletteColor } from '../palette/activePalette';

export { getHEXAColor, getHSLARawColor };

const checker = new ContrastRatioChecker();

// const excludeColors = [DEFAULT_WHITE_COLOR, DEFAULT_BLACK_COLOR];

export const isValidColorValue = (value: string, formats: ColorFormat[] = ['hex', 'rgb', 'hsl']): boolean => {
    const trimmed = value.trim().toLowerCase();

    const hexPattern = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i;
    const rgbPattern = /^rgb\(\s*(\d{1,3}%?\s*,\s*){2}\d{1,3}%?\s*\)$/i;
    const hslPattern = /^hsl\(\s*\d{1,3}(\.\d+)?\s*,\s*\d{1,3}(\.\d+)?%\s*,\s*\d{1,3}(\.\d+)?%\s*\)$/i;

    if (formats.length === 0) {
        return hexPattern.test(trimmed) || rgbPattern.test(trimmed) || hslPattern.test(trimmed);
    }

    return formats.some((format) => {
        if (format === 'hex') {
            return hexPattern.test(trimmed);
        }
        if (format === 'rgb') {
            return rgbPattern.test(trimmed);
        }
        if (format === 'hsl') {
            return hslPattern.test(trimmed);
        }

        return false;
    });
};

export type ColorFormat = 'hex' | 'rgb' | 'hsl';

export const detectColorFormat = (color: string): ColorFormat => {
    const trimmed = color.trim().toLowerCase();

    if (trimmed.startsWith('#')) {
        return 'hex';
    }

    if (trimmed.startsWith('rgb')) {
        return 'rgb';
    }

    if (trimmed.startsWith('hsl')) {
        return 'hsl';
    }

    return 'hex';
};

/**
 * Значение прозрачного состояния по формуле или `null`, если для альфа-канала в таблице нет правила или у правила нет
 * операции этого состояния.
 */
export const getTransparentColor = (color: string, type: FormulaMode, mode: ThemeMode) => {
    const hsl = getHSLARawColor(color);
    const a = hsl.alpha();

    const result = formulas[type].transparent[mode].find(({ condition }) => inRange(a, condition.alpha));

    return (state: OperationKind): string | null => {
        const newAlpha = result?.operation[state]?.(a);
        return newAlpha === undefined ? null : hsl.alpha(newAlpha).round().hexa();
    };
};

/**
 * Значение непрозрачного состояния по формуле или `null`, если для цвета в таблице нет правила. Светлота, оттенок и
 * насыщенность уже округлены `getHSLARawColor` до целого, поэтому дробных промежутков между правилами нет.
 */
export const getSolidColor = (color: string, type: FormulaMode, mode: ThemeMode) => {
    const hsl = getHSLARawColor(color);
    const l = hsl.lightness();
    const h = hsl.hue();
    const s = hsl.saturationl();

    const result = formulas[type].solid[mode].find(
        ({ condition: { lightness, hue, saturation } }) =>
            inRange(l, lightness) && inRange(h, hue) && inRange(s, saturation),
    );

    return (state: OperationKind): string | null => {
        const newLightness = result?.operation[state]?.(l);
        return newLightness === undefined ? null : hsl.lightness(newLightness).round().hexa();
    };
};

export const getStateColor = (color: string, type: FormulaMode, mode: ThemeMode) => {
    const hsl = getHSLARawColor(color);

    return hsl.alpha() === 1 ? getSolidColor(color, type, mode) : getTransparentColor(color, type, mode);
};

/**
 * Набор формул по фону подтемы: `default` — режим темы, подтемы на тёмном фоне (`on-dark`, `dark` у `background`) —
 * тёмный, на светлом (`on-light`, `light`) — светлый, `inverse` — противоположный режиму темы. Правило подтверждено
 * дизайном и совпадает с опубликованной темой sdds_serv.
 */
export const stateFormulaMode = (themeMode: ThemeMode, subgroup: string): ThemeMode => {
    if (subgroup.includes('dark')) return 'dark';
    if (subgroup.includes('light')) return 'light';
    if (subgroup === 'inverse') return themeMode === 'light' ? 'dark' : 'light';
    return themeMode;
};

/** Состояния значения по формуле; `null` — для цвета нет правила таблицы. */
export interface StateColorValues {
    active: string | null;
    hover: string | null;
    brightness: string | null;
}

/**
 * Состояния `-active`, `-hover` и `-brightness` значения токена группы [groupName] и подгруппы [subgroupName] темы
 * [themeMode] — `undefined`, если у группы нет формулы. Ссылка на палитру разрешается по группе токена [tokenName].
 */
export const getAdditionalColorValues = (
    value: string,
    themeMode: string,
    groupName: string,
    subgroupName: string,
    tokenName?: string,
): StateColorValues | undefined => {
    const sectionName = sectionToFormulaMap[groupName.toLocaleLowerCase()];
    if (!sectionName) return undefined;
    const restoredValue = restorePaletteColor(value, -1, tokenName);
    const state = getStateColor(restoredValue, sectionName, stateFormulaMode(themeMode as ThemeMode, subgroupName));
    return { active: state('active'), hover: state('hover'), brightness: state('brightness') };
};

/** `tokenName` — токен, для которого показывается цвет: ссылка разрешается по его группе палитры. */
export const getNormalizedColor = (color: string, opacity?: number, preserveFormat?: boolean, tokenName?: string) => {
    if (/^(general|additional)\./.test(color)) {
        const value = opacity !== undefined ? `[${color}][${opacity}]` : `[${color}]`;
        return restorePaletteColor(value, -1, tokenName);
    }

    const baseHex = getHEXAColor(color).slice(0, 7);
    const alphaHex = opacity !== undefined && opacity < 1 ? getAlphaHex(opacity) : '';
    const finalHex = baseHex + alphaHex;

    if (!preserveFormat) {
        return finalHex;
    }

    return convertColor(finalHex)[detectColorFormat(color)];
};

export const checkIsColorContrast = (color?: string, background?: string, threshold = 2) => {
    try {
        return getContrastRatio(color, background) > threshold;
    } catch {
        return 0;
    }
};

export const getContrastRatio = (color?: string, background?: string) => {
    const colorHex = getHEXAColor(color || '#FFFFFF');
    const backgroundHex = getHEXAColor(background || '#000000');

    const first = colorHex?.length === 9 ? colorHex.slice(0, -2) : colorHex;
    const second = backgroundHex?.length === 9 ? backgroundHex.slice(0, -2) : backgroundHex;

    return Number(roundTo(checker.getContrastRatioByHex(first, second), 2));
};

export const convertColor = (input: string): ColorFormats => {
    const el = document.createElement('div');
    el.style.color = input.trim();
    document.body.appendChild(el);

    const computed = getComputedStyle(el).color;
    document.body.removeChild(el);

    const rgbMatch = computed.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)/);

    if (!rgbMatch) {
        throw new Error(`Unable to parse color: "${input}"`);
    }

    const r = parseInt(rgbMatch[1], 10);
    const g = parseInt(rgbMatch[2], 10);
    const b = parseInt(rgbMatch[3], 10);
    const a = rgbMatch[4] !== undefined ? parseFloat(rgbMatch[4]) : 1;
    const rgb = a < 1 ? `rgba(${r}, ${g}, ${b}, ${a})` : `rgb(${r}, ${g}, ${b})`;

    const toHex = (x: number) => x.toString(16).toUpperCase().padStart(2, '0');
    const hex = '#' + toHex(r) + toHex(g) + toHex(b) + (a < 1 ? toHex(Math.round(a * 255)) : '');

    const hsla = getHSLARawColor(rgb);
    const [h, s, l] = hsla.color.map(Math.round);
    const hsl = a < 1 ? `hsla(${h}, ${s}%, ${l}%, ${a})` : `hsl(${h}, ${s}%, ${l}%)`;

    return { hex, rgb, hsl };
};

export const getColorAndOpacity = (value: string | string[]) => {
    const extractAlphaFromHex = (hex: string) => {
        hex = hex.replace('#', '').trim();

        if (hex.length === 8) {
            const alpha = parseInt(hex.slice(-2), 16);
            return Number((alpha / 255).toFixed(2));
        }

        return 1;
    };

    if (!value || Array.isArray(value)) {
        return ['#FFFFFF', 1] as const;
    }

    if (typeof value === 'string' && value.startsWith('[') && value.endsWith(']')) {
        const [, color, opacity] = extractColors(value);
        return [color, Number(opacity ?? 1)] as const;
    }

    const hex = value.startsWith('#') ? value : getHEXAColor(value);
    const opacity = extractAlphaFromHex(hex);
    const color = opacity < 1 || hex.length === 9 ? hex.slice(0, -2) : hex;

    return [color, opacity] as const;
};

export const getCorpColor = (accentValue: string, saturationValue: string) =>
    `general.${accentValue}.${saturationValue}`;

export const separatedCorpColor = (value?: string) =>
    value ? (value.split('.').length === 3 ? value.split('.') : ['', '', '']) : '';

export const getAlphaHex = (opacity?: number) =>
    opacity !== undefined
        ? Math.round(opacity * 255)
              .toString(16)
              .padStart(2, '0')
              .toUpperCase()
        : undefined;
