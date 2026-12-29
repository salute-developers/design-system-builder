import { describe, expect, it, vi } from 'vitest';

import type { TenantTokenValueDto, TenantTokenValueInputDto } from '../api/editorContracts';
import type { PaletteLink, PaletteTokenRef, ThemePalette } from '../modules/palette';
import { stateBaseFromValues, stateItems } from '../pages/colors/colorTokenEditor';
import { getAdditionalColorValues } from '../utils/color';
import { recomputeRampStates, type RampStatesDeps } from './recomputeRampStates';

const context = { projectId: 'p', designSystemId: 'd', tenantId: 't' };
const slot = { type: 'general' as const, shade: 'malachite' };

/** Палитра до операции: растяжка malachite группы accent и шаблон. */
const before = {
    tenantId: 't',
    editRevision: 5,
    template: [],
    tokens: [],
    groups: [
        {
            id: 'accent',
            ramps: [
                {
                    slot,
                    steps: [
                        { step: 500, value: '#1A9E5C' },
                        { step: 600, value: '#168A50' },
                    ],
                },
            ],
        },
    ],
} as unknown as ThemePalette;

const tokens: PaletteTokenRef[] = [
    { id: 'base', name: 'text.default.accent', displayName: null },
    { id: 'hover', name: 'text.default.accent-hover', displayName: null },
    { id: 'active', name: 'text.default.accent-active', displayName: null },
    { id: 'base2', name: 'text.default.positive', displayName: null },
    { id: 'hover2', name: 'text.default.positive-hover', displayName: null },
    { id: 'grad', name: 'surface.default.accent-gradient', displayName: null },
    { id: 'grad-hover', name: 'surface.default.accent-gradient-hover', displayName: null },
    { id: 'outline', name: 'outline.default.accent', displayName: null },
    { id: 'outline-hover', name: 'outline.default.accent-hover', displayName: null },
    { id: 'dark', name: 'text.on-dark.accent', displayName: null },
    { id: 'dark-hover', name: 'text.on-dark.accent-hover', displayName: null },
];

const link = (tokenId: string, step: number, extra: Partial<PaletteLink> = {}): PaletteLink => ({
    tokenId,
    tokenName: tokens.find((token) => token.id === tokenId)!.name,
    displayName: null,
    groupId: 'accent',
    mode: 'light',
    step,
    opacity: null,
    platforms: ['web', 'ios', 'android'],
    ...extra,
});

let revision = 0;
const row = (
    tokenId: string,
    platform: 'web' | 'ios' | 'android',
    value: string | unknown[],
    extra: Partial<TenantTokenValueDto> = {},
): TenantTokenValueDto => ({
    id: `${tokenId}:${platform}`,
    tokenId,
    tenantId: 't',
    platform,
    mode: 'light',
    value: Array.isArray(value) ? value : [value],
    editRevision: ++revision,
    ...extra,
});

/** Основа со ссылкой на ступень: значения платформ разрешены сервером в [hex]. */
const refRows = (tokenId: string, ref: string, hex: string) =>
    (['web', 'ios', 'android'] as const).map((platform) =>
        row(tokenId, platform, hex, { paletteRef: ref, sourceValue: [ref] }),
    );

const hexRows = (tokenId: string, hex: string, extra: Partial<TenantTokenValueDto> = {}) =>
    (['web', 'ios', 'android'] as const).map((platform) => row(tokenId, platform, hex, extra));

const deps = (links: PaletteLink[], values: TenantTokenValueDto[], overrides: Partial<RampStatesDeps> = {}) => {
    const save = vi.fn(async (_values: TenantTokenValueInputDto[], editRevision: number) => ({
        editRevision: editRevision + 1,
    }));
    const value: RampStatesDeps = {
        links: vi.fn(async () => links),
        tokens: () => tokens,
        drafted: () => false,
        readValues: vi.fn(async (ids: string[]) => values.filter((item) => ids.includes(item.tokenId))),
        stateValues: (member, state, rows, tokenId) =>
            stateItems(member, state, (mode) => stateBaseFromValues(rows, tokenId, 'color', mode), 'keep'),
        save,
        ...overrides,
    };
    return { deps: value, save };
};

const saved = (save: ReturnType<typeof deps>['save']) =>
    (save.mock.calls[0]?.[0] ?? []).map((item) => `${item.tokenId}:${item.platform}:${item.mode}=${item.value}`);

describe('recomputeRampStates', () => {
    it('замена источника malachite → arctic пересчитывает hover и active от новой ступени 600', async () => {
        const { deps: d, save } = deps(
            [link('base', 600)],
            [
                ...refRows('base', '[general.malachite.600]', '#0A8A66'),
                ...hexRows('hover', '#1BA563'),
                ...hexRows('active', '#126F41'),
            ],
        );
        const result = await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(d.links).toHaveBeenCalledWith(context, { groupId: 'accent', slot });
        expect(save).toHaveBeenCalledTimes(1);
        expect(save.mock.calls[0][1]).toBe(7);
        expect(saved(save).sort()).toEqual(
            [
                'active:android:light=#0DAF82',
                'active:ios:light=#0DAF82',
                'active:web:light=#0DAF82',
                'hover:android:light=#10D59E',
                'hover:ios:light=#10D59E',
                'hover:web:light=#10D59E',
            ].sort(),
        );
        expect(save.mock.calls[0][0].every((item) => item.paletteId === null && item.baseRevision > 0)).toBe(true);
        expect(result).toEqual({ saved: 6, editRevision: 8 });
    });

    it('правка ступени 500 не трогает токены со ссылкой на 600', async () => {
        const { deps: d, save } = deps(
            [link('base', 600), link('base2', 500)],
            [
                ...refRows('base', '[general.malachite.600]', '#168A50'),
                ...hexRows('hover', '#1BA563'),
                ...hexRows('active', '#126F41'),
                ...refRows('base2', '[general.malachite.500]', '#0A8A66'),
                ...hexRows('hover2', '#1A9E5C'),
            ],
        );
        await recomputeRampStates(context, { groupId: 'accent', slot, step: 500 }, before, 7, d);
        expect(d.links).toHaveBeenCalledWith(context, { groupId: 'accent', slot, step: 500 });
        expect(saved(save).every((item) => item.startsWith('hover2:'))).toBe(true);
        expect(saved(save)).toContain('hover2:web:light=#10D59E');
    });

    it('прозрачная ссылка считается по таблице прозрачных цветов', async () => {
        const { deps: d, save } = deps(
            [link('base', 500, { opacity: 0.12 })],
            [
                ...refRows('base', '[general.malachite.500][0.12]', '#0A8A661F'),
                ...hexRows('hover', '#1A9E5C1F'),
                ...hexRows('active', '#1A9E5C1F'),
            ],
        );
        await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        const expected = getAdditionalColorValues('#0A8A661F', 'light', 'text', 'default')!;
        const stored = (hex: string) => (hex.toUpperCase().endsWith('FF') ? hex.slice(0, 7) : hex).toUpperCase();
        expect(expected.hover).not.toBe(expected.active);
        expect(saved(save)).toContain(`hover:web:light=${stored(expected.hover!)}`);
        expect(saved(save)).toContain(`active:web:light=${stored(expected.active!)}`);
    });

    it('состояние с выключенной формулой не меняется, а состояние по формуле пересчитывается', async () => {
        const { deps: d, save } = deps(
            [link('base', 600)],
            [
                ...refRows('base', '[general.malachite.600]', '#0A8A66'),
                ...hexRows('hover', '#123456', { detached: true }),
                ...hexRows('active', '#126F41'),
            ],
        );
        await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(saved(save).length).toBe(3);
        expect(saved(save).every((item) => item.startsWith('active:'))).toBe(true);
    });

    it('основа-градиент и неизменившийся цвет основы не пересчитываются', async () => {
        const gradient = ['linear-gradient(90deg, [general.malachite.600] 0%, #FFFFFF 100%)'];
        const { deps: d, save } = deps(
            [link('grad', 600), link('base', 600)],
            [
                row('grad', 'web', gradient, { paletteRef: null, sourceValue: gradient }),
                ...hexRows('grad-hover', '#000000'),
                // Цвет ступени 600 не изменился: ручной подбор состояний сохраняется.
                ...refRows('base', '[general.malachite.600]', '#168A50'),
                ...hexRows('hover', '#ABCDEF'),
                ...hexRows('active', '#ABCDEF'),
            ],
        );
        const result = await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(save).not.toHaveBeenCalled();
        expect(result).toEqual({ saved: 0, editRevision: null });
    });

    it('удаление с заменой берёт прежние связи и цвет удаляемого слота до операции', async () => {
        const { deps: d, save } = deps(
            [],
            [
                ...refRows('base', '[general.arctic.600]', '#0A8A66'),
                ...hexRows('hover', '#1BA563'),
                ...hexRows('active', '#126F41'),
            ],
        );
        await recomputeRampStates(
            context,
            { groupId: 'accent', slot, previousLinks: [link('base', 600)] },
            before,
            7,
            d,
        );
        expect(d.links).not.toHaveBeenCalled();
        expect(saved(save)).toContain('hover:web:light=#10D59E');
    });

    it('без связанных значений запросы значений не отправляются', async () => {
        const { deps: d, save } = deps([], []);
        const result = await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(d.readValues).not.toHaveBeenCalled();
        expect(save).not.toHaveBeenCalled();
        expect(result).toEqual({ saved: 0, editRevision: null });
    });

    it('токены черновика клиента и токены-состояния со своей ссылкой пропускаются', async () => {
        const { deps: d, save } = deps(
            [
                link('base', 600),
                link('hover', 600),
                { ...link('base', 600), tokenId: 'draft:text.default.new', tokenName: 'text.default.new' },
            ],
            [
                ...refRows('base', '[general.malachite.600]', '#0A8A66'),
                ...refRows('hover', '[general.malachite.600]', '#0A8A66'),
                ...hexRows('active', '#126F41'),
            ],
            { drafted: (tokenId) => tokenId === 'base' },
        );
        const result = await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(save).not.toHaveBeenCalled();
        expect(result.saved).toBe(0);
    });

    it('цвет без правила таблицы сохраняет существующее значение состояния', async () => {
        // outline dark L 97, S 70: правила нет.
        const { deps: d, save } = deps(
            [link('outline', 600, { mode: 'dark' })],
            [
                ...refRows('outline', '[general.malachite.600]', '#F2F9FD').map((item) => ({
                    ...item,
                    mode: 'dark' as const,
                })),
                ...hexRows('outline-hover', '#123456', { mode: 'dark' }),
            ],
        );
        const result = await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(save).not.toHaveBeenCalled();
        expect(result.saved).toBe(0);
    });

    it('состояние с записью черновика пропускается', async () => {
        const { deps: d, save } = deps(
            [link('base', 600)],
            [
                ...refRows('base', '[general.malachite.600]', '#0A8A66'),
                ...hexRows('hover', '#1BA563'),
                ...hexRows('active', '#126F41'),
            ],
            { drafted: (tokenId) => tokenId === 'hover' },
        );
        await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(saved(save).every((item) => item.startsWith('active:'))).toBe(true);
    });

    it('подтема on-dark: тёмная формула и выключение формулы по значению подгруппы default', async () => {
        const values = [...refRows('dark', '[general.malachite.600]', '#7B5CF5'), ...hexRows('dark-hover', '#000000')];
        const first = deps([link('dark', 600)], values);
        await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, first.deps);
        expect(saved(first.save)).toContain('dark-hover:web:light=#B9A9F9');

        const off = deps([link('dark', 600)], [...values, ...hexRows('hover', '#1BA563', { detached: true })]);
        await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, off.deps);
        expect(off.save).not.toHaveBeenCalled();
    });

    it('своё значение iOS со ссылкой на другую растяжку не пересчитывается при изменённом web', async () => {
        const { deps: d, save } = deps(
            [link('base', 600, { platforms: ['web', 'android'] })],
            [
                row('base', 'web', '#0A8A66', {
                    paletteRef: '[general.malachite.600]',
                    sourceValue: ['[general.malachite.600]'],
                }),
                row('base', 'android', '#0A8A66', {
                    paletteRef: '[general.malachite.600]',
                    sourceValue: ['[general.malachite.600]'],
                }),
                row('base', 'ios', '#FF0000', {
                    paletteRef: '[general.red.600]',
                    sourceValue: ['[general.red.600]'],
                    overridden: true,
                }),
                ...hexRows('hover', '#1BA563'),
                ...hexRows('active', '#126F41'),
            ],
        );
        await recomputeRampStates(context, { groupId: 'accent', slot }, before, 7, d);
        expect(saved(save).some((item) => item.includes(':ios:'))).toBe(false);
        expect(saved(save)).toContain('hover:android:light=#10D59E');
    });
});
