import type { PlatformType, PlatformsVariations } from '../../types';
import { getAdditionalColorValues } from '../../../../utils/color';

import { ColorToken } from '../../tokens';

/**
 * Состояния `-hover`, `-active` и `-brightness` токена для экспорта темы архивом — тем же расчётом, что в редакторе:
 * набор формул по фону подтемы. Состояние без правила для цвета не выгружается.
 */
export const getAdditionalColorThemeTokens = (
    token: ColorToken,
): PlatformsVariations['color'][PlatformType] | undefined => {
    const [mode, category, subgroup = 'default'] = token.getName().split('.');
    const values = getAdditionalColorValues(token.getValue('web'), mode, category, subgroup, token.getName());

    if (!values) {
        return undefined;
    }

    return Object.fromEntries(
        (['hover', 'active', 'brightness'] as const).flatMap((state) => {
            const value = values[state];
            return value === null ? [] : [[`${token.getName()}-${state}`, value]];
        }),
    );
};
