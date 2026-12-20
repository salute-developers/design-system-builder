import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

import {
    clipStops,
    normalizeNativeLayer,
    type FractionStop,
    type NormalizableLayer,
} from './nativeGradientNormalization';

/** Общие векторы нормализации, которые проверяет и `NativeGradientNormalizerTest` в `frontend-kt` `feature-theme`. */
const vectors = JSON.parse(
    readFileSync(
        resolve(
            process.cwd(),
            '../../../frontend-kt/feature-theme/src/jvmTest/resources/native-gradient-normalization-vectors.json',
        ),
        'utf8',
    ),
) as {
    layers: { name: string; platform: 'ios' | 'android'; input: NormalizableLayer[]; expected: NormalizableLayer[] }[];
    stops: { name: string; input: FractionStop[]; expected: FractionStop[] }[];
};

const HEX8 = /^#[0-9A-F]{8}$/i;

/** Значения совпадают: числа — до 1e-6, цвета `#RRGGBBAA` — до единицы канала, остальное — точно. */
const expectClose = (actual: unknown, expected: unknown, path: string): void => {
    if (typeof expected === 'number') {
        expect(Math.abs((actual as number) - expected), path).toBeLessThan(1e-6);
    } else if (typeof expected === 'string' && HEX8.test(expected) && typeof actual === 'string' && HEX8.test(actual)) {
        const channels = (color: string) => [1, 3, 5, 7].map((i) => parseInt(color.slice(i, i + 2), 16));
        const [a, e] = [channels(actual), channels(expected)];
        expect(
            a.every((value, i) => Math.abs(value - e[i]) <= 1),
            `${path}: ${actual} != ${expected}`,
        ).toBe(true);
    } else if (Array.isArray(expected)) {
        expect(Array.isArray(actual) && actual.length, path).toBe(expected.length);
        expected.forEach((item, i) => expectClose((actual as unknown[])[i], item, `${path}[${i}]`));
    } else if (expected && typeof expected === 'object') {
        expect(Object.keys(actual as object).sort(), path).toEqual(Object.keys(expected).sort());
        Object.entries(expected).forEach(([key, value]) =>
            expectClose((actual as Record<string, unknown>)[key], value, `${path}.${key}`),
        );
    } else {
        expect(actual, path).toEqual(expected);
    }
};

describe('normalizeNativeLayer', () => {
    it.each(vectors.layers.map((item) => [item.name, item] as const))('%s', (name, item) => {
        expectClose(
            item.input.map((layer) => normalizeNativeLayer(layer)),
            item.expected,
            name,
        );
    });
});

describe('clipStops', () => {
    it.each(vectors.stops.map((item) => [item.name, item] as const))('%s', (name, item) => {
        expectClose(clipStops(item.input), item.expected, name);
    });
});
