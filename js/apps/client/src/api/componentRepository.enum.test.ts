import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { ComponentEditorBundleDto } from './editorContracts';

const { get } = vi.hoisted(() => ({ get: vi.fn() }));
vi.mock('./http', () => ({ http: { get } }));
vi.mock('./editorReads', () => ({
    readEditor: (url: string, request: unknown) => get(url, request),
    invalidateEditorReads: vi.fn(),
}));
vi.mock('../utils/featureFlags', () => ({ isComponentEditorEnabled: () => true }));

import { Config, EnumProp, isColorSchemeVariation, resolveSelectedProps } from '../controllers';
import { componentRepository } from './componentRepository';

const context = { projectId: 'project-1', designSystemId: 'ds-1', tenantId: 'tenant-1' };

/** editor-bundle TextField: рантайм-проп `labelPlacement` на пересечении и роль цветовой схемы у вариации `tone`. */
const bundle = (colorSchemeVariationId?: string | null): ComponentEditorBundleDto => ({
    component: { id: 'c-text-field', name: 'TextField', description: null, platform: 'web' },
    appearances: [
        { id: 'a-default', designSystemId: 'ds-1', componentId: 'c-text-field', name: null, isDefault: true },
    ],
    export: {
        components: [
            {
                componentName: 'text-field',
                styleName: 'default',
                config: {
                    ...(colorSchemeVariationId === undefined ? {} : { colorSchemeVariationId }),
                    invariants: {},
                    defaults: [],
                    variations: [
                        {
                            id: 'tone',
                            name: 'tone',
                            variationId: 'v-tone',
                            values: [{ name: 'default', styleId: 's-tone', properties: {} }],
                        },
                        {
                            id: 'size',
                            name: 'size',
                            variationId: 'v-size',
                            values: [
                                {
                                    name: 'xs',
                                    styleId: 's-xs',
                                    properties: { labelPlacement: { type: 'enum', value: 'inner' } },
                                },
                                {
                                    name: 'xs',
                                    styleId: 's-xs',
                                    targets: [{ properties: [{ id: 'labelPlacement', value: 'outer' }] }],
                                    properties: { labelPlacement: { type: 'enum', value: 'none' } },
                                },
                            ],
                        },
                        {
                            id: 'labelPlacement',
                            name: 'labelPlacement',
                            variationId: 'v-label',
                            values: [{ name: 'outer', styleId: 's-outer', properties: {} }],
                        },
                        {
                            id: 'view',
                            name: 'view',
                            variationId: 'v-view',
                            values: [{ name: 'default', styleId: 's-view', properties: {} }],
                        },
                    ],
                },
            },
        ],
    },
    properties: [
        {
            id: 'p-label',
            name: 'labelPlacement',
            type: 'enum',
            description: null,
            values: ['none', 'outer', 'inner'],
            defaultValue: 'outer',
        },
    ],
    platformParams: [{ id: '1', propertyId: 'p-label', platform: 'web', name: 'labelPlacement' }],
    propertyVariations: [],
    variations: [
        { id: 'v-tone', name: 'tone' },
        { id: 'v-size', name: 'size' },
        { id: 'v-label', name: 'labelPlacement' },
        { id: 'v-view', name: 'view' },
    ],
    styles: [
        { id: 's-tone', variationId: 'v-tone', name: 'default' },
        { id: 's-xs', variationId: 'v-size', name: 'xs' },
        { id: 's-outer', variationId: 'v-label', name: 'outer' },
        { id: 's-view', variationId: 'v-view', name: 'default' },
    ],
    dependencies: [],
    dependencyComponents: [],
});

const load = async (colorSchemeVariationId?: string | null) => {
    get.mockResolvedValue({ data: bundle(colorSchemeVariationId) });
    const [meta] = await componentRepository.loadComponentData(context, undefined, 'web', 'TextField', 'c-text-field');
    return meta;
};

describe('загрузка рантайм-пропа enum', () => {
    beforeEach(() => get.mockReset());

    it('переносит список и значение по умолчанию в API компонента', async () => {
        const meta = await load('tone');
        expect(meta.sources.api).toEqual([
            expect.objectContaining({
                id: 'p-label',
                type: 'enum',
                values: ['none', 'outer', 'inner'],
                defaultValue: 'outer',
            }),
        ]);
    });

    it('не теряет значение enum на пересечении', async () => {
        const config = new Config(await load('tone'));
        const [combination] = config.getCombinations();
        expect(combination.styleIDs).toEqual(['s-xs', 's-outer']);
        const prop = combination.props.getProp('p-label');
        expect(prop).toBeInstanceOf(EnumProp);
        expect(prop?.getValue()).toBe('none');
        expect(resolveSelectedProps(config, ['s-xs', 's-outer']).get('p-label')?.prop.getValue()).toBe('none');
    });

    it('берёт цветовую схему по роли оформления из выгрузки', async () => {
        const config = new Config(await load('tone'));
        const scheme = config.getVariations().filter((variation) => isColorSchemeVariation(config, variation));
        expect(scheme.map((variation) => variation.getID())).toEqual(['v-tone']);
    });

    it('без поля роли в выгрузке узнаёт цветовую схему по имени view', async () => {
        const config = new Config(await load());
        expect(config.getColorSchemeVariationID()).toBeUndefined();
        const scheme = config.getVariations().filter((variation) => isColorSchemeVariation(config, variation));
        expect(scheme.map((variation) => variation.getID())).toEqual(['v-view']);
    });
});
