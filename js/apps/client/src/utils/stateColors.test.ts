import { describe, expect, it } from 'vitest';

import cases from './__fixtures__/syntax-sdds-serv.json';
import { getAdditionalColorValues, getStateColor, stateFormulaMode } from './color';

/** [группа, цвет, режим, базовый, `-hover`, `-active`] — значения `--*syntax-*` темы sdds_serv (`@salutejs/sdds-themes`). */
type SyntaxCase = [string, string, 'light' | 'dark', string, string, string];

describe('getAdditionalColorValues: группа syntax', () => {
    it.each(cases as SyntaxCase[])('syntax.%s.%s (%s) даёт -hover и -active темы sdds_serv', (group, _color, mode, base, hover, active) => {
        const values = getAdditionalColorValues(base, mode, 'syntax', group);
        expect(values).toBeDefined();
        expect(values!.hover?.toUpperCase()).toBe(hover);
        expect(values!.active?.toUpperCase()).toBe(active);
    });
});

describe('getAdditionalColorValues: набор формул по фону подтемы', () => {
    it('on-dark в светлой теме считается тёмной формулой', () => {
        const values = getAdditionalColorValues('#7B5CF5', 'light', 'text', 'on-dark');
        expect(values?.hover?.toUpperCase()).toBe('#B9A9F9FF');
        expect(values?.active?.toUpperCase()).toBe('#633FF3FF');
    });

    it('inverse считается формулой противоположного режима', () => {
        expect(stateFormulaMode('light', 'inverse')).toBe('dark');
        expect(stateFormulaMode('dark', 'inverse')).toBe('light');
    });

    it('default считается формулой режима темы', () => {
        expect(stateFormulaMode('light', 'default')).toBe('light');
        expect(stateFormulaMode('dark', 'default')).toBe('dark');
    });

    it('подтемы background dark и light считаются по своему фону в любом режиме', () => {
        for (const mode of ['light', 'dark'] as const) {
            expect(stateFormulaMode(mode, 'dark')).toBe('dark');
            expect(stateFormulaMode(mode, 'light')).toBe('light');
            expect(stateFormulaMode(mode, 'on-light')).toBe('light');
        }
    });

    it('группа без формулы не считается', () => {
        expect(getAdditionalColorValues('#7B5CF5', 'light', 'background', 'default')).toBeUndefined();
    });
});

describe('getStateColor: цвет без правила и округление', () => {
    it('возвращает null, а не белый, если для цвета нет правила', () => {
        const state = getStateColor('#F2F9FD', 'stroke', 'dark');
        expect(state('hover')).toBeNull();
        expect(state('active')).toBeNull();
        expect(getAdditionalColorValues('#F2F9FD', 'dark', 'outline', 'default')).toEqual({
            hover: null,
            active: null,
            brightness: null,
        });
    });

    it('сравнивает с границами светлоту, округлённую до целого', () => {
        // #4C4C4C: светлота 29,8 до округления — правило светлоты 30–79, серый текст: hover 0, active 0,8·l.
        const state = getStateColor('#4C4C4C', 'text', 'light');
        expect(state('hover')?.toUpperCase()).toBe('#000000FF');
        expect(state('active')?.toUpperCase()).toBe('#3D3D3DFF');
    });
});
