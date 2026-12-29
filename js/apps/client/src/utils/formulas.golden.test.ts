import { getHSLARawColor } from '@salutejs/plasma-tokens-utils';
import { describe, expect, it } from 'vitest';

import { bcpLightSolidReport, bcpLightTransparentReport } from './__fixtures__/bcpLightReport';
import { figmaAlpha, figmaSolid, type FigmaOperation, type FigmaSolidRow } from './__fixtures__/figmaStateFormulas';
import { getStateColor } from './color';

type Section = keyof typeof figmaSolid;
type Mode = 'light' | 'dark';

const clamp = (value: number, max: number) => Math.min(max, Math.max(0, value));

/** Значение по операции из таблицы Figma: светлота в процентах или альфа-канал в долях. */
const apply = (operation: FigmaOperation, value: number, max: number) => {
    if (operation.startsWith('inv*')) return clamp((max - value) * Number(operation.slice(4)), max);
    if (operation.startsWith('*')) return clamp(value * Number(operation.slice(1)), max);
    if (operation.startsWith('=')) return clamp(Number(operation.slice(1)), max);
    return clamp(value + Number(operation), max);
};

const inRange = (value: number, [from, to]: [number, number]) => value >= from && value <= to;

/**
 * Цвета внутри условий строки — середина и края диапазонов — после приведения к HSL так же, как это делает расчёт
 * состояний. Края ловят сдвинутые границы соседних правил.
 */
const samplesOf = ([lightness, hue, saturation]: FigmaSolidRow) => {
    const mid = ([from, to]: [number, number]) => Math.round((from + to) / 2);
    const hues = [mid(hue), hue[0] + 1, hue[1] - 1];
    const saturations = [mid(saturation), saturation[0], saturation[1]];
    const lightnesses = [mid(lightness), lightness[0], lightness[1]];
    const samples = new Map<string, { hex: string; lightness: number }>();
    for (const h of hues)
        for (const s of saturations)
            for (const l of lightnesses) {
                const hex = getHSLARawColor(`hsl(${h}, ${s}%, ${l}%)`).hex();
                const hsl = getHSLARawColor(hex);
                const fits =
                    inRange(hsl.lightness(), lightness) &&
                    inRange(hsl.hue(), hue) &&
                    inRange(hsl.saturationl(), saturation);
                if (fits) samples.set(hex, { hex, lightness: hsl.lightness() });
            }
    if (!samples.size) throw new Error(`Нет образца для строки ${JSON.stringify([lightness, hue, saturation])}`);
    return [...samples.values()];
};

const lightnessOf = (color: string | null) => (color === null ? NaN : getHSLARawColor(color).lightness());
const alphaOf = (color: string | null) => (color === null ? NaN : getHSLARawColor(color).alpha());

describe('таблица формул совпадает с таблицей Figma', () => {
    for (const section of Object.keys(figmaSolid) as Section[]) {
        for (const mode of ['light', 'dark'] as Mode[]) {
            for (const row of figmaSolid[section][mode]) {
                it(`${section} ${mode} непрозрачный L${row[0].join('–')} H${row[1].join('–')} S${row[2].join('–')}`, () => {
                    for (const sample of samplesOf(row)) {
                        const hsl = getHSLARawColor(sample.hex);
                        // Строки Figma местами пересекаются: действует первая подходящая, как в расчёте.
                        const [, , , hoverOp, activeOp] = figmaSolid[section][mode].find(
                            ([l, h, s]) => inRange(hsl.lightness(), l) && inRange(hsl.hue(), h) && inRange(hsl.saturationl(), s),
                        )!;
                        const state = getStateColor(sample.hex, section, mode);
                        const hover = apply(hoverOp, sample.lightness, 100);
                        const active = apply(activeOp, sample.lightness, 100);
                        expect(Math.abs(lightnessOf(state('hover')) - hover), `${sample.hex} hover`).toBeLessThanOrEqual(1);
                        expect(Math.abs(lightnessOf(state('active')) - active), `${sample.hex} active`).toBeLessThanOrEqual(1);
                    }
                });
            }
            for (const [alpha] of figmaAlpha[section][mode]) {
                it(`${section} ${mode} прозрачный α${alpha.join('–')}`, () => {
                    for (const percent of new Set([alpha[0], Math.round((alpha[0] + alpha[1]) / 2), alpha[1]])) {
                        const color = getHSLARawColor('#080808').alpha(percent / 100).hexa();
                        const sample = getHSLARawColor(color).alpha();
                        const [, hover, active] = figmaAlpha[section][mode].find(([range]) =>
                            inRange(Math.round(sample * 100), range),
                        )!;
                        const state = getStateColor(color, section, mode);
                        expect(Math.abs(alphaOf(state('hover')) - apply(hover, sample, 1)), `α${percent} hover`).toBeLessThanOrEqual(0.01);
                        expect(Math.abs(alphaOf(state('active')) - apply(active, sample, 1)), `α${percent} active`).toBeLessThanOrEqual(0.01);
                    }
                });
            }
        }
    }
});

describe('эталон отчёта дизайнера по sdds-bcp light', () => {
    it.each(bcpLightSolidReport)('%s %s %s %s', (type, _token, _family, hex, hover, active) => {
        const state = getStateColor(hex, type, 'light');
        expect(Math.abs(lightnessOf(state('hover')) - hover)).toBeLessThanOrEqual(1.05);
        expect(Math.abs(lightnessOf(state('active')) - active)).toBeLessThanOrEqual(1.05);
    });

    it.each(bcpLightTransparentReport)('%s α%i%%', (type, alpha, hover, active) => {
        const color = getHSLARawColor('#080808').alpha(alpha / 100).hexa();
        const state = getStateColor(color, type, 'light');
        expect(Math.abs(alphaOf(state('hover')) * 100 - hover)).toBeLessThanOrEqual(1);
        expect(Math.abs(alphaOf(state('active')) * 100 - active)).toBeLessThanOrEqual(1);
    });
});
