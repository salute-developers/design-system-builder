import { beforeEach, describe, expect, it, vi } from 'vitest';

const { get, put, post, patch, remove } = vi.hoisted(() => ({
    get: vi.fn(),
    put: vi.fn(),
    post: vi.fn(),
    patch: vi.fn(),
    remove: vi.fn(),
}));
vi.mock('./http', () => ({ http: { get, put, post, patch, delete: remove } }));
vi.mock('./editorReads', () => ({
    readEditor: (url: string, request: unknown) => get(url, request),
    invalidateEditorReads: vi.fn(),
    invalidateEditorResources: vi.fn(),
}));

import { Config } from '../controllers';
import { textFieldMeta } from '../controllers/componentBuilder/__fixtures__/textFieldMeta';
import { isStateRejection } from './autosaveHttp';
import { componentRepository } from './componentRepository';
import { componentStructureRepository } from './componentStructureRepository';
import type { PendingComponentMutation } from './editorContracts';

const context = { projectId: 'project-1', designSystemId: 'ds-1', tenantId: 'tenant-1' };
const root = '/api/projects/project-1/design-systems/ds-1';
const meta = textFieldMeta();

/** Правка модели редактора и мутация автосохранения из снимков до и после. */
const mutationOf = (edit: (config: Config) => void): PendingComponentMutation => {
    const config = new Config(textFieldMeta());
    const before = structuredClone(config.getMeta());
    edit(config);
    return { componentName: 'TextField', before, after: config.getMeta(), idempotencyKeys: {} };
};

describe('запись значения enum в каждый источник', () => {
    beforeEach(() => {
        [get, put, post, patch, remove].forEach((mock) => mock.mockReset());
        // Токен с тем же именем, что значение enum: значение всё равно уходит литералом.
        get.mockImplementation(async (url: string) =>
            url.endsWith('/tokens') ? { data: [{ id: 'token-none', name: 'none' }] } : { data: [] },
        );
        post.mockImplementation(async (url: string) => ({
            data: url.endsWith('/state-sets/resolve') ? { id: 'set-empty' } : {},
            headers: {},
        }));
        put.mockResolvedValue({ data: {}, headers: {} });
    });

    it('инвариант: литерал в value, без ссылки на токен', async () => {
        const mutation = mutationOf((config) => config.addToken('labelPlacement', 'none', meta.sources.api));
        await componentRepository.saveComponentMutation(context, meta, mutation, {});

        const created = post.mock.calls.find(([url]) => url === `${root}/invariant-property-values`);
        expect(created?.[1]).toEqual({
            value: 'none',
            propertyId: 'labelPlacement',
            componentId: 'c-text-field',
            appearanceId: 'a-default',
            stateSetId: 'set-empty',
        });
    });

    it('значение вариации: литерал в value стиля', async () => {
        const mutation = mutationOf((config) =>
            config.addToken('labelPlacement', 'none', meta.sources.api, 'v-size', 's-m'),
        );
        await componentRepository.saveComponentMutation(context, meta, mutation, {});

        const created = post.mock.calls.find(([url]) => url === `${root}/variation-property-values`);
        expect(created?.[1]).toMatchObject({ value: 'none', propertyId: 'labelPlacement', styleId: 's-m' });
        expect(created?.[1]).not.toHaveProperty('tokenId');
    });

    it('пересечение: литерал в value операции оформления', async () => {
        await componentStructureRepository.setCombinationValue(
            context,
            'a-default',
            ['s-xs', 'l-outer'],
            'labelPlacement',
            'none',
        );

        expect(put).toHaveBeenCalledWith(
            `${root}/appearances/a-default/property-values`,
            {
                propertyId: 'labelPlacement',
                styleIds: ['s-xs', 'l-outer'],
                tokenId: null,
                value: 'none',
                adjustment: null,
            },
            { headers: { 'Idempotency-Key': expect.any(String) } },
        );
    });

    it('литерал, похожий на ссылку на токен, уходит как есть без tokenId', async () => {
        get.mockImplementation(async (url: string) =>
            url.endsWith('/tokens') ? { data: [{ id: 'token-text', name: 'text.default.primary' }] } : { data: [] },
        );
        const mutation = mutationOf((config) =>
            config.addToken('labelPlacement', 'text.default.primary', meta.sources.api),
        );
        await componentRepository.saveComponentMutation(context, meta, mutation, {});

        const created = post.mock.calls.find(([url]) => url === `${root}/invariant-property-values`);
        expect(created?.[1]).toMatchObject({ value: 'text.default.primary', propertyId: 'labelPlacement' });
        expect(created?.[1]).not.toHaveProperty('tokenId');
    });

    it('литерал в квадратных скобках не теряет скобки', async () => {
        const mutation = mutationOf((config) =>
            config.addToken('labelPlacement', '[auto]', meta.sources.api, 'v-size', 's-m'),
        );
        await componentRepository.saveComponentMutation(context, meta, mutation, {});

        const created = post.mock.calls.find(([url]) => url === `${root}/variation-property-values`);
        expect(created?.[1]).toMatchObject({ value: '[auto]', propertyId: 'labelPlacement', styleId: 's-m' });
    });

    it('выбор литерала сбрасывает поправку и прозрачность записи, сохранённые до смены типа', async () => {
        const stored = textFieldMeta();
        const xs = stored.sources.configs[0].config.variations[1].styles[0];
        xs.props = xs.props.map((prop) =>
            prop.id === 'labelPlacement' ? { ...prop, adjustment: '2', alpha: 0.5 } : prop,
        );
        get.mockImplementation(async (url: string) => {
            if (url.endsWith('/state-sets')) return { data: [{ id: 'set-empty', stateIds: [] }] };
            if (url.includes('/variation-property-values/by-appearance/'))
                return {
                    data: [
                        {
                            id: 'value-xs',
                            styleId: 's-xs',
                            propertyId: 'labelPlacement',
                            stateSetId: 'set-empty',
                            value: 'inner',
                        },
                    ],
                };
            return { data: [] };
        });
        patch.mockResolvedValue({ data: {}, headers: {} });
        const config = new Config(stored);
        const before = structuredClone(config.getMeta());
        config.updateToken('labelPlacement', 'inner', 'v-size', 's-xs');
        const prop = config.getStyleByVariation('v-size', 's-xs')!.getProps().getProp('labelPlacement')!;
        expect(prop.getAdjustment()).toBeUndefined();
        expect(prop.getAlpha()).toBeUndefined();
        await componentRepository.saveComponentMutation(
            context,
            stored,
            { componentName: 'TextField', before, after: config.getMeta(), idempotencyKeys: {} },
            {},
        );

        expect(patch).toHaveBeenCalledWith(
            `${root}/variation-property-values/value-xs`,
            { tokenId: null, value: 'inner', adjustment: null, alpha: null },
            expect.anything(),
        );
    });

    it('пересечение: литерал не ищет токен и не теряет скобки', async () => {
        await componentStructureRepository.setCombinationValue(
            context,
            'a-default',
            ['s-xs', 'l-outer'],
            'labelPlacement',
            '[text.default.primary]',
            undefined,
            undefined,
            undefined,
            undefined,
            true,
        );

        expect(get).not.toHaveBeenCalled();
        expect(put).toHaveBeenCalledWith(
            `${root}/appearances/a-default/property-values`,
            {
                propertyId: 'labelPlacement',
                styleIds: ['s-xs', 'l-outer'],
                tokenId: null,
                value: '[text.default.primary]',
                adjustment: null,
            },
            { headers: { 'Idempotency-Key': expect.any(String) } },
        );
    });

    it('отказ invalid_enum_value не повторяется: правка отбрасывается с причиной', async () => {
        post.mockImplementation(async (url: string) => {
            if (url.endsWith('/state-sets/resolve')) return { data: { id: 'set-empty' }, headers: {} };
            throw Object.assign(new Error('Request failed'), {
                isAxiosError: true,
                response: { status: 400, data: { error: 'invalid_enum_value' } },
            });
        });
        const mutation = mutationOf((config) => config.addToken('labelPlacement', 'hidden', meta.sources.api));

        const error = await componentRepository.saveComponentMutation(context, meta, mutation, {}).catch((e) => e);
        expect(isStateRejection(error)).toBe(true);
        expect((error as Error).message).toBe('Значение не входит в список допустимых');
    });
});
