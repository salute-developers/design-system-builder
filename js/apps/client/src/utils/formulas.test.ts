import { createHash } from 'node:crypto';
import { describe, expect, it } from 'vitest';

import { formulas } from './formulas';

describe('общие операции цветовых формул', () => {
    it('сохраняет все диапазоны, порядок правил и результаты прежней таблицы', () => {
        // Отпечаток полной таблицы и результатов каждой операции; обновлён вместе с эталоном Figma (formulas.golden.test.ts).
        // Строковое кодирование различает NaN, бесконечности и отрицательный ноль.
        const samples = [-Infinity, -1, -0, 0, 0.01, 0.1, 0.5, 1, 25.5, 50, 99.5, 100, 101, Infinity, NaN];
        const evaluated = JSON.stringify(formulas, (_key, value) => {
            if (typeof value !== 'function') return value;
            return samples.map((input) => {
                const output = value(input);
                return Object.is(output, -0) ? '-0' : String(output);
            });
        });
        expect(createHash('sha256').update(evaluated).digest('hex')).toBe(
            'e191c2d13c5e8b6dcf030209c5654d96faa16dd8c6666f8d719d6dccbc36de7d',
        );
    });

    it('переиспользует одинаковые операции вместо создания сотен функций', () => {
        const operations: Array<(value: number) => number> = [];
        JSON.stringify(formulas, (_key, value) => {
            if (typeof value === 'function') operations.push(value);
            return value;
        });
        expect(operations).toHaveLength(384);
        expect(new Set(operations).size).toBe(61);
    });
});
