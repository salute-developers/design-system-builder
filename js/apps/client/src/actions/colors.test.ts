import { describe, expect, it } from 'vitest';

import cases from './__fixtures__/syntax-sdds-serv.json';
import { getAdditionalColorValues } from './colors';

/** [группа, цвет, режим, базовый, `-hover`, `-active`] — значения `--*syntax-*` темы sdds_serv (`@salutejs/sdds-themes`). */
type SyntaxCase = [string, string, 'light' | 'dark', string, string, string];

describe('getAdditionalColorValues: группа syntax', () => {
    it.each(cases as SyntaxCase[])('syntax.%s.%s (%s) даёт -hover и -active темы sdds_serv', (group, _color, mode, base, hover, active) => {
        const values = getAdditionalColorValues(base, mode, 'syntax', group);
        expect(values).toBeDefined();
        const [activeValue, hoverValue] = values!;
        expect(hoverValue.toUpperCase()).toBe(hover);
        expect(activeValue.toUpperCase()).toBe(active);
    });
});
