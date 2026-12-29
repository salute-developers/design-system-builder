import { describe, expect, it } from 'vitest';

import { Theme } from '../controllers';
import { importTokensToTheme } from './importTokens';

const emptyTheme = () =>
    new Theme('tenant', '1.0.0', {
        color: [],
        gradient: [],
        shape: [],
        shadow: [],
        spacing: [],
        typography: [],
        fontFamily: [],
    } as never);

const importColor = (name: string, color: string) => {
    const theme = emptyTheme();
    importTokensToTheme(
        {
            id: 'ds',
            name: 'ds',
            projectName: 'p',
            localStyles: [{ name, initialName: name, paints: [{ type: 'color', color, opacity: '1' }] }],
        },
        theme,
    );
    return (state: string) => theme.getToken(`${name}-${state}`, 'color')?.getValue('web');
};

describe('importTokensToTheme: состояния цвета', () => {
    it('создаёт -hover и -active по формуле фона подтемы и не создаёт -brightness', () => {
        const state = importColor('light.text.on-dark.accent', '#7B5CF5');
        expect(String(state('hover')).toUpperCase()).toBe('#B9A9F9FF');
        expect(String(state('active')).toUpperCase()).toBe('#633FF3FF');
        expect(state('brightness')).toBeUndefined();
    });

    it('без правила для цвета даёт состоянию значение токена, а не белый', () => {
        const state = importColor('dark.outline.default.accent', '#F2F9FD');
        expect(String(state('hover')).toUpperCase()).toBe('#F2F9FD');
        expect(String(state('active')).toUpperCase()).toBe('#F2F9FD');
    });
});
