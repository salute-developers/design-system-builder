import { DesignSystem } from '../controllers';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const invalidateEditorResources = vi.hoisted(() => vi.fn());
const { pluginUrl, platformParams, get, put, post, patch, remove } = vi.hoisted(() => ({
    pluginUrl: { value: undefined as string | undefined },
    platformParams: { value: false },
    get: vi.fn(),
    put: vi.fn(),
    post: vi.fn(),
    patch: vi.fn(),
    remove: vi.fn(),
}));
vi.mock('./index', () => ({ http: { get, put, post, patch, delete: remove }, PROJECTS_URL: '/api/projects' }));
vi.mock('../composePreview', async (importOriginal) => ({
    ...(await importOriginal<typeof import('../composePreview')>()),
    getComposePreviewPluginUrl: () => pluginUrl.value,
    resolveComposePreviewPluginUrl: async () => pluginUrl.value,
}));
vi.mock('./http', () => ({ http: { get, put, post, patch, delete: remove } }));
// Контракты репозиториев не зависят от реального времени сетевого планировщика;
// его интервалы, отмена, объединение и повторы проверяются отдельно в editorReads.test.ts.
vi.mock('./editorReads', () => ({
    readEditor: (url: string, request: unknown, body?: unknown) =>
        // Дополнения модели компонентов (web-параметры, вариации свойств, шаблоны, связи) — пустые списки; параметры
        // платформ тест может подменить сам: `property-platform-params` читается и для Compose.
        ['/property-platform-params', '/property-variations', '/component-config/web-adapter', '/component-deps'].some(
            (suffix) => url.endsWith(suffix) && !(suffix === '/property-platform-params' && platformParams.value),
        )
            ? Promise.resolve({ data: [] })
            : body === undefined
              ? get(url, request)
              : post(url, body, request),
    invalidateEditorReads: vi.fn(),
    invalidateEditorResources,
}));

import { loadThemeEditor } from './themeEditorRepository';
import { tokenRepository } from './tokenRepository';
import { componentRepository } from './componentRepository';
import { StateRejection } from './autosaveHttp';
import { versionJournalRepository } from './versionJournalRepository';
import type { PendingComponentMutation } from './editorContracts';

import { AndroidGradient, GradientToken, IOSGradient, Theme, WebGradient } from '../controllers';
import { parseCssLayer } from '../modules/sizeTokens';

const context = { projectId: 'project-1', designSystemId: 'ds-1', tenantId: 'tenant-1' };
const reply = (tenantId: string, color: string) => (url: string) => {
    if (url.endsWith('/projects/project-1')) return { data: { name: 'Platform', effectiveRole: 'editor' } };
    if (url.endsWith('/design-systems/ds-1')) return { data: { id: 'ds-1', name: 'System' } };
    if (url.endsWith(`/tenants/${tenantId}`))
        return { data: { id: tenantId, designSystemId: 'ds-1', name: tenantId, editRevision: 3 } };
    if (url.endsWith('/design-systems/ds-1/tokens'))
        return {
            data: [
                {
                    id: 'token-1',
                    designSystemId: 'ds-1',
                    name: 'surface.default.accent',
                    type: 'color',
                    displayName: null,
                    description: null,
                    enabled: true,
                },
            ],
        };
    if (url.endsWith(`/tenants/${tenantId}/token-values`))
        return {
            data: ['web', 'ios', 'android'].flatMap((platform) =>
                ['light', 'dark'].map((mode, index) => ({
                    id: `value-${platform}-${mode}`,
                    tokenId: 'token-1',
                    tenantId,
                    platform,
                    mode,
                    value: color,
                    editRevision: index + 1,
                })),
            ),
        };
    if (url.endsWith('/design-system-components')) return { data: [] };
    if (url.endsWith('/components')) return { data: [] };
    if (url.endsWith('/appearances')) return { data: [] };
    if (url.endsWith('/property-platform-params')) return { data: [] };
    if (url.endsWith('/design-systems/ds-1/versions'))
        return {
            data: [
                {
                    id: 'version-1',
                    designSystemId: 'ds-1',
                    sequenceNumber: 1,
                    revision: 1,
                    version: '0.1.0',
                    changelog: 'Initial',
                    publishedAt: '2026-01-01T00:00:00Z',
                },
            ],
        };
    throw new Error(`Unexpected URL ${url}`);
};

beforeEach(() => {
    pluginUrl.value = undefined;
    platformParams.value = false;
    get.mockReset();
    put.mockReset();
    post.mockReset();
    post.mockImplementation((url: string) => {
        if (url.endsWith('/component-config/export')) return Promise.resolve({ data: { components: [] } });
        throw new Error(`Unexpected POST ${url}`);
    });
    patch.mockReset();
    remove.mockReset();
});

describe('ThemeEditorRepository with the component editor disabled', () => {
    afterEach(() => {
        vi.unstubAllEnvs();
    });

    it('loads web components for the colour screen but not Compose ones', async () => {
        vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'false');
        pluginUrl.value = 'http://plugin.example/';
        get.mockImplementation((url: string) => Promise.resolve(reply('tenant-1', '#111111')(url)));

        const snapshot = await loadThemeEditor(context);
        const model = DesignSystem.fromSnapshot({
            name: snapshot.designSystem.name,
            ...snapshot,
        });
        expect(model.getParameters()).toMatchObject(context);

        // «Цвета» берут из модели web-компонентов связи токенов, пары контраста и канвас: флаг их не отключает.
        const exports = post.mock.calls.filter(([url]) => String(url).endsWith('/component-config/export'));
        expect(exports).toHaveLength(1);
        expect(exports[0][1]).toMatchObject({ platform: 'web' });
        expect(snapshot.composeComponentsData).toEqual([]);
        expect(snapshot.themeData.variations.color.web['light.surface.default.accent']).toBe('#111111');
    });

    it('requests component configs when the section is enabled', async () => {
        vi.stubEnv('VITE_COMPONENT_EDITOR_ENABLED', 'true');
        get.mockImplementation((url: string) => Promise.resolve(reply('tenant-1', '#111111')(url)));

        await loadThemeEditor(context);

        expect(post.mock.calls.filter(([url]) => String(url).endsWith('/component-config/export'))).toHaveLength(2);
    });
});

describe('ThemeEditorRepository Compose components', () => {
    const configsOf = (compose: ReturnType<typeof meta>[], web: ReturnType<typeof meta>[] = []) => {
        const catalog = [
            ...web.map((item) => ({
                id: `web-${item.name}`,
                name: item.name,
                platform: 'web',
                description: item.description,
            })),
            ...compose.map((item) => ({
                id: `compose-${item.name}`,
                name: item.name,
                platform: 'compose',
                description: item.description,
            })),
        ];
        post.mockImplementation((url: string, body?: { platform?: string }) => {
            if (!url.endsWith('/component-config/export')) throw new Error(`Unexpected POST ${url}`);
            return Promise.resolve({
                data: {
                    components: (body?.platform === 'compose' ? compose : web).flatMap((item) =>
                        item.sources.configs.map(() => ({
                            componentName: item.name,
                            styleName: 'default',
                            config: { invariants: {}, defaults: [], variations: [] },
                        })),
                    ),
                },
            });
        });
        return (url: string) => {
            if (url.endsWith('/components')) return Promise.resolve({ data: catalog });
            if (url.endsWith('/design-system-components'))
                return Promise.resolve({
                    data: catalog.map((item) => ({
                        id: `link-${item.id}`,
                        designSystemId: 'ds-1',
                        componentId: item.id,
                    })),
                });
            if (url.includes('/properties') || url.includes('/variations')) return Promise.resolve({ data: [] });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        };
    };
    const config = {
        id: 'default',
        name: 'default',
        config: { defaultVariations: [], invariantProps: [], variations: [] },
    };
    const meta = (name: string, configs: unknown[] = [config]) => ({
        name,
        description: name,
        sources: { api: [], variations: [], configs },
    });

    it('loads configured Compose components even without a preview plugin', async () => {
        get.mockImplementation(configsOf([meta('BasicButton')]));

        const snapshot = await loadThemeEditor(context);

        expect(snapshot.composeComponentsData.map((item) => item.name)).toEqual(['BasicButton']);
        expect(post.mock.calls.some(([, body]) => body?.platform === 'compose')).toBe(true);
    });

    it('loads Compose components separately and binds them to the plugin by name', async () => {
        pluginUrl.value = 'http://plugin.example/';
        get.mockImplementation(configsOf([meta('Avatar')], [meta('Avatar')]));

        const snapshot = await loadThemeEditor(context);

        expect(snapshot.componentsData.map((item) => item.platform)).toEqual(['web']);
        expect(snapshot.composeComponentsData).toEqual([
            expect.objectContaining({
                name: 'Avatar',
                platform: 'compose',
                preview: { compose: { componentId: 'Avatar', storyId: 'Avatar' } },
            }),
        ]);
    });

    it('hides Compose components that have no configuration in the design system', async () => {
        pluginUrl.value = 'http://plugin.example/';
        get.mockImplementation(configsOf([meta('Avatar'), meta('DropdownLoadingState', []), meta('Wheel', [])]));

        const snapshot = await loadThemeEditor(context);

        expect(snapshot.composeComponentsData.map((item) => item.name)).toEqual(['Avatar']);
    });

    it('keeps the editor usable when Compose components fail to load', async () => {
        pluginUrl.value = 'http://plugin.example/';
        const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
        post.mockImplementation((url: string, body?: { platform?: string }) =>
            body?.platform === 'compose'
                ? Promise.reject(new Error('HTTP 500'))
                : Promise.resolve({ data: { components: [] } }),
        );
        get.mockImplementation((url: string, options?: { params?: any }) =>
            options?.params?.platform === 'compose'
                ? Promise.reject(new Error('HTTP 500'))
                : Promise.resolve(reply('tenant-1', '#111111')(url)),
        );

        const snapshot = await loadThemeEditor(context);

        expect(snapshot.composeComponentsData).toEqual([]);
        expect(error).toHaveBeenCalled();
        error.mockRestore();
    });
});

describe('ThemeEditorRepository', () => {
    it('keeps the opacity of palette references stored through paletteId', async () => {
        const repository = { load: loadThemeEditor };
        get.mockImplementation((url: string) => {
            if (url.endsWith('/tenants/tenant-1/token-values'))
                return Promise.resolve({
                    data: [
                        {
                            tokenId: 'token-1',
                            tenantId: 'tenant-1',
                            platform: 'web',
                            mode: 'dark',
                            paletteId: 'p1',
                            value: ['0.56'],
                        },
                        {
                            tokenId: 'token-1',
                            tenantId: 'tenant-1',
                            platform: 'web',
                            mode: 'light',
                            paletteId: 'p1',
                            value: null,
                        },
                    ],
                });
            if (url.endsWith('/design-systems/catalog/palette'))
                return Promise.resolve({ data: [{ id: 'p1', type: 'general', shade: 'amber', saturation: 300 }] });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });
        const snapshot = await repository.load(context);
        expect(snapshot.themeData.variations.color.web['dark.surface.default.accent']).toBe(
            '[general.amber.300][0.56]',
        );
        expect(snapshot.themeData.variations.color.web['light.surface.default.accent']).toBe('[general.amber.300]');
    });

    it('edits the palette reference of a color resolved by the theme palette', async () => {
        const repository = { load: loadThemeEditor };
        get.mockImplementation((url: string) => {
            if (url.endsWith('/tenants/tenant-1/token-values'))
                return Promise.resolve({
                    data: [
                        {
                            tokenId: 'token-1',
                            tenantId: 'tenant-1',
                            platform: 'web',
                            mode: 'dark',
                            paletteId: null,
                            paletteRef: '[general.green.500][0.8]',
                            value: ['#1F8A70CC'],
                        },
                        {
                            tokenId: 'token-1',
                            tenantId: 'tenant-1',
                            platform: 'web',
                            mode: 'light',
                            value: ['#FFFFFF'],
                        },
                    ],
                });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });
        const snapshot = await repository.load(context);
        expect(snapshot.themeData.variations.color.web['dark.surface.default.accent']).toBe('[general.green.500][0.8]');
        expect(snapshot.themeData.variations.color.web['light.surface.default.accent']).toBe('#FFFFFF');
        expect(get).not.toHaveBeenCalledWith(
            expect.stringMatching(/\/design-systems\/catalog\/palette$/),
            expect.anything(),
        );
    });
});

describe('Editor repositories', () => {
    it('limits parallel component detail requests below the gateway burst', async () => {
        const components = Array.from({ length: 24 }, (_, index) => ({
            id: `component-${index}`,
            name: `Component ${index}`,
            description: null,
            platform: 'web',
        }));
        let active = 0;
        let maximum = 0;
        post.mockResolvedValue({
            data: {
                components: components.map((component) => ({
                    componentName: component.name,
                    styleName: 'default',
                    config: { invariants: {}, defaults: [], variations: [] },
                })),
            },
        });
        const detail = async (data: unknown[]) => {
            active += 1;
            maximum = Math.max(maximum, active);
            await new Promise((resolve) => setTimeout(resolve, 2));
            active -= 1;
            return { data };
        };
        get.mockImplementation((url: string) => {
            if (url.endsWith('/design-system-components')) {
                return Promise.resolve({
                    data: components.map((component, index) => ({
                        id: `link-${index}`,
                        designSystemId: 'ds-1',
                        componentId: component.id,
                    })),
                });
            }
            if (url.endsWith('/components')) return Promise.resolve({ data: components });
            if (url.endsWith('/appearances')) return Promise.resolve({ data: [] });
            if (url.includes('/properties')) return detail([]);
            if (url.includes('/variations')) return detail([]);
            throw new Error(`Unexpected GET ${url}`);
        });

        const result = await componentRepository.loadComponentData(context);

        expect(result).toHaveLength(24);
        expect(maximum).toBeLessThanOrEqual(4);
    });

    it('does not load per-component metadata for links with no exported configuration', async () => {
        get.mockImplementation(async (url: string) => {
            if (url.endsWith('/design-system-components'))
                return { data: [{ componentId: 'empty', designSystemId: 'ds-1' }] };
            if (url.endsWith('/components')) return { data: [{ id: 'empty', name: 'Empty', platform: 'web' }] };
            if (url.endsWith('/appearances')) return { data: [] };
            throw new Error(`Unnecessary GET ${url}`);
        });
        expect(await componentRepository.loadComponentData(context)).toEqual([]);
        expect(get).toHaveBeenCalledTimes(3);
    });

    it('loads component configurations only through ds-service versioned endpoints', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/design-system-components'))
                return Promise.resolve({
                    data: [{ id: 'link-1', designSystemId: 'ds-1', componentId: 'component-1' }],
                });
            if (url.endsWith('/components'))
                return Promise.resolve({
                    data: [{ id: 'component-1', name: 'Button', description: 'Button', platform: 'web' }],
                });
            if (url.endsWith('/appearances'))
                return Promise.resolve({
                    data: [
                        {
                            id: 'appearance-1',
                            designSystemId: 'ds-1',
                            componentId: 'component-1',
                            name: 'default',
                        },
                    ],
                });
            if (url.endsWith('/components/component-1/properties'))
                return Promise.resolve({
                    data: [{ id: 'property-1', name: 'background', type: 'color', description: null }],
                });
            if (url.endsWith('/components/component-1/variations'))
                return Promise.resolve({ data: [{ id: 'variation-1', name: 'size' }] });
            if (url.endsWith('/variations/variation-1/styles'))
                return Promise.resolve({ data: [{ id: 'style-1', variationId: 'variation-1', name: 'm' }] });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });
        post.mockImplementation((_url: string, body: { platform: string }) =>
            Promise.resolve({
                data: {
                    components:
                        body.platform === 'web'
                            ? [
                                  {
                                      componentName: 'button',
                                      styleName: 'default',
                                      config: {
                                          invariants: { background: { type: 'color', default: '#112233' } },
                                          defaults: [{ id: 'size', value: 'm' }],
                                          variations: [{ id: 'size', name: 'size', values: [] }],
                                      },
                                  },
                              ]
                            : [],
                },
            }),
        );

        const snapshot = await loadThemeEditor(context);
        expect(snapshot.componentsData).toHaveLength(1);
        expect(snapshot.componentsData[0].sources.configs[0]).toMatchObject({
            id: 'appearance-1',
            name: 'default',
            config: {
                defaultVariations: [{ variationID: 'variation-1', styleID: 'style-1' }],
                invariantProps: [{ id: 'property-1', value: '#112233' }],
            },
        });
        expect(get.mock.calls.some(([url]) => String(url).includes('/legacy/'))).toBe(false);
    });

    it('maps Compose parameters of a property from property-platform-params', async () => {
        platformParams.value = true;
        get.mockImplementation((url: string) => {
            if (url.endsWith('/design-system-components'))
                return Promise.resolve({
                    data: [{ id: 'link-1', designSystemId: 'ds-1', componentId: 'component-1' }],
                });
            if (url.endsWith('/components'))
                return Promise.resolve({
                    data: [{ id: 'component-1', name: 'Button', description: null, platform: 'compose' }],
                });
            if (url.endsWith('/appearances')) return Promise.resolve({ data: [] });
            if (url.endsWith('/property-platform-params'))
                return Promise.resolve({
                    data: [
                        { id: 'p-1', propertyId: 'property-1', platform: 'compose', name: 'color' },
                        { id: 'p-2', propertyId: 'property-1', platform: 'compose', name: 'alpha' },
                        { id: 'p-3', propertyId: 'property-1', platform: 'xml', name: 'sd_color' },
                    ],
                });
            if (url.endsWith('/components/component-1/properties'))
                return Promise.resolve({
                    data: [
                        { id: 'property-1', name: 'background', type: 'color', description: null },
                        { id: 'property-2', name: 'shape', type: 'shape', description: null },
                    ],
                });
            if (url.endsWith('/components/component-1/variations')) return Promise.resolve({ data: [] });
            throw new Error(`Unexpected GET ${url}`);
        });
        post.mockResolvedValue({
            data: {
                components: [
                    {
                        componentName: 'button',
                        styleName: 'default',
                        config: { invariants: {}, defaults: [], variations: [] },
                    },
                ],
            },
        });

        const [meta] = await componentRepository.loadComponentData(context, undefined, 'compose');

        expect(meta.sources.api.map((property) => property.platformMappings)).toEqual([
            { xml: null, compose: 'color,alpha', ios: null, web: null },
            { xml: null, compose: null, ios: null, web: null },
        ]);
    });

    it('loads only values of the selected tenant and keeps tenant snapshots independent', async () => {
        get.mockImplementation((url: string) => Promise.resolve(reply('tenant-1', '#111111')(url)));
        const first = await loadThemeEditor(context);
        get.mockImplementation((url: string) => Promise.resolve(reply('tenant-2', '#222222')(url)));
        const second = await loadThemeEditor({ ...context, tenantId: 'tenant-2' });
        expect(first.themeData.variations.color.web['light.surface.default.accent']).toBe('#111111');
        expect(second.themeData.variations.color.web['light.surface.default.accent']).toBe('#222222');
        expect(first.parameters.tenantId).toBe('tenant-1');
        expect(first.parameters.projectName).toBe('Platform');
        expect(first.parameters.packagesName).toBe('System');
        expect(first.publicationVersion).toBe('0.1.1');
        expect(second.parameters.tenantId).toBe('tenant-2');
    });

    it('keeps an untouched Theme gradient array-shaped when opening the colors editor', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/design-systems/ds-1/tokens'))
                return Promise.resolve({
                    data: [
                        {
                            id: 'gradient-1',
                            designSystemId: 'ds-1',
                            name: 'surface.default.gradient',
                            type: 'gradient',
                            displayName: 'Gradient',
                            description: null,
                            enabled: true,
                        },
                    ],
                });
            if (url.endsWith('/tenants/tenant-1/token-values'))
                return Promise.resolve({
                    data: ['web', 'ios', 'android'].map((platform) => ({
                        tokenId: 'gradient-1',
                        tenantId: 'tenant-1',
                        platform,
                        mode: null,
                        value: ['linear-gradient(90deg, #000 0%, #fff 100%)'],
                    })),
                });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });

        const snapshot = await loadThemeEditor(context);
        const gradient = new GradientToken(snapshot.themeData.meta.tokens[0], {
            web: new WebGradient(snapshot.themeData.variations.gradient.web['surface.default.gradient']),
            ios: new IOSGradient(snapshot.themeData.variations.gradient.ios['surface.default.gradient']),
            android: new AndroidGradient(snapshot.themeData.variations.gradient.android['surface.default.gradient']),
        });
        const theme = new Theme('Untouched', '0.1.0', {
            color: [],
            gradient: [gradient],
            shadow: [],
            shape: [],
            spacing: [],
            typography: [],
            fontFamily: [],
        });

        expect(snapshot.themeData.variations.gradient.web['surface.default.gradient']).toEqual([
            'linear-gradient(90deg, #000 0%, #fff 100%)',
        ]);
        expect(theme.getTokens('gradient')).toHaveLength(1);
    });

    it('keeps single-layer and multi-layer shadows array-shaped for the shadow editor', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/design-systems/ds-1/tokens'))
                return Promise.resolve({
                    data: ['single', 'multi'].map((name) => ({
                        id: `shadow-${name}`,
                        designSystemId: 'ds-1',
                        name: `down.soft.${name}`,
                        type: 'shadow',
                        displayName: name,
                        description: null,
                        enabled: true,
                    })),
                });
            if (url.endsWith('/tenants/tenant-1/token-values'))
                return Promise.resolve({
                    data: ['single', 'multi'].flatMap((name) =>
                        ['web', 'ios', 'android'].map((platform) => ({
                            tokenId: `shadow-${name}`,
                            tenantId: 'tenant-1',
                            platform,
                            mode: null,
                            value:
                                platform === 'web'
                                    ? name === 'single'
                                        ? ['0rem 1rem 2rem -0.5rem #0000003D']
                                        : ['0rem 1rem 2rem -0.5rem #0000003D', '0rem 0.25rem 0.5rem #00000014']
                                    : name === 'single'
                                      ? [
                                            {
                                                color: '#0000003D',
                                                offsetX: 0,
                                                offsetY: 16,
                                                spreadRadius: -8,
                                                blurRadius: 32,
                                            },
                                        ]
                                      : [
                                            {
                                                color: '#0000003D',
                                                offsetX: 0,
                                                offsetY: 16,
                                                spreadRadius: -8,
                                                blurRadius: 32,
                                            },
                                            {
                                                color: '#00000014',
                                                offsetX: 0,
                                                offsetY: 4,
                                                spreadRadius: 0,
                                                blurRadius: 8,
                                            },
                                        ],
                        })),
                    ),
                });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });

        const snapshot = await loadThemeEditor(context);
        const single = snapshot.themeData.variations.shadow.web['down.soft.single'];
        const multi = snapshot.themeData.variations.shadow.web['down.soft.multi'];

        expect(single).toEqual(['0rem 1rem 2rem -0.5rem #0000003D']);
        expect(multi).toHaveLength(2);
        expect(single.map(parseCssLayer)).toEqual([
            { offsetX: 0, offsetY: 16, blur: 32, spread: -8, color: '#0000003D' },
        ]);
    });

    it('rejects a tenant from another design system instead of selecting a fallback', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/tenants/tenant-1'))
                return Promise.resolve({
                    data: { id: 'tenant-1', designSystemId: 'other', name: 'Wrong', editRevision: 0 },
                });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });
        await expect(loadThemeEditor(context)).rejects.toThrow('TENANT_DESIGN_SYSTEM_MISMATCH');
    });

    it('saves the active tenant with its revision through the batch endpoint', async () => {
        put.mockResolvedValue({ data: { editRevision: 4, values: [] } });
        const values = [
            {
                tokenId: 'token-1',
                platform: 'web' as const,
                mode: 'light' as const,
                value: '#111111',
                baseRevision: 2,
            },
        ];
        await expect(tokenRepository.saveTenantValues(context, 3, values)).resolves.toEqual({
            editRevision: 4,
            values: [],
            mutationMetadata: [],
        });
        expect(put).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/tenants/tenant-1/token-values',
            { editRevision: 3, values },
            { headers: { 'X-DS-Base-Revision': '0', 'Idempotency-Key': expect.any(String) } },
        );
        expect(put.mock.calls[0][1]).not.toHaveProperty('values.0.tenantId');
    });

    it('creates a token and persists all platform values with one recoverable request', async () => {
        post.mockResolvedValue({ data: { id: 'token-created' } });
        put.mockResolvedValue({
            data: {
                editRevision: 5,
                values: [
                    {
                        id: 'value-1',
                        tokenId: 'token-created',
                        tenantId: 'tenant-1',
                        platform: 'web',
                        mode: 'light',
                        value: '#111111',
                        editRevision: 2,
                    },
                ],
            },
            headers: {
                'x-ds-mutation-metadata': JSON.stringify([
                    { entityType: 'token-value', entityId: 'value-1', revision: 2, warnings: [] },
                ]),
            },
        });
        const result = await tokenRepository.saveTokenMutation(
            context,
            undefined,
            {
                tokenName: 'light.surface.custom',
                kind: 'create',
                change: {
                    type: 'color',
                    values: { web: '#111111', ios: '#222222', android: '#333333' },
                    description: 'Custom',
                    enabled: true,
                    meta: { name: 'surface.custom', tags: [], displayName: 'Custom' },
                },
            },
            4,
            1,
            {},
            'request-key',
        );
        expect(post).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/tokens',
            expect.objectContaining({ name: 'surface.custom' }),
            { headers: { 'X-DS-Base-Revision': '1', 'Idempotency-Key': 'request-key' } },
        );
        expect(put).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/tenants/tenant-1/token-values',
            expect.objectContaining({
                editRevision: 4,
                values: expect.arrayContaining([
                    expect.objectContaining({ tokenId: 'token-created', platform: 'web', mode: 'light' }),
                    expect.objectContaining({ tokenId: 'token-created', platform: 'ios', mode: 'light' }),
                    expect.objectContaining({ tokenId: 'token-created', platform: 'android', mode: 'light' }),
                ]),
            }),
            { headers: { 'X-DS-Base-Revision': '0', 'Idempotency-Key': 'request-key:values' } },
        );
        expect(result).toEqual({
            tokenId: 'token-created',
            editRevision: 5,
            baseRevision: 1,
            valueBaseRevisions: { 'token-created:web:light': 2 },
            values: [expect.objectContaining({ id: 'value-1', value: '#111111', editRevision: 2 })],
        });
    });

    it('повторяет шаги с прежними ключами и не перезаписывает чужое значение после потерянного ответа', async () => {
        const replies = new Map<string, unknown>();
        let value = 'initial';
        let writes = 0;
        let loseResponse = true;
        patch.mockResolvedValue({ data: {}, headers: {} });
        put.mockImplementation(async (_url, body, config) => {
            const key = config.headers['Idempotency-Key'];
            if (replies.has(key)) return replies.get(key);
            value = body.values[0].value;
            writes += 1;
            const response = { data: { editRevision: 5, values: [] }, headers: {} };
            replies.set(key, response);
            if (loseResponse) {
                loseResponse = false;
                throw new Error('lost response');
            }
            return response;
        });
        const mutation = {
            tokenName: 'accent',
            kind: 'update' as const,
            definitionPatch: { description: 'Mine' },
            change: {
                type: 'color' as const,
                values: { web: '#111111', ios: undefined, android: undefined },
                enabled: true,
            },
        };
        const save = () => tokenRepository.saveTokenMutation(context, 'token-1', mutation, 4, 1, {}, 'stable');
        await expect(save()).rejects.toThrow('lost response');
        value = 'foreign fresh value';
        await save();
        expect(value).toBe('foreign fresh value');
        expect(writes).toBe(1);
        expect(put.mock.calls[0]).toEqual(put.mock.calls[1]);
        expect(patch.mock.calls[0]).toEqual(patch.mock.calls[1]);
        expect(patch.mock.calls[0][2].headers['Idempotency-Key']).toBe('stable:definition');
        expect(put.mock.calls[0][2].headers['Idempotency-Key']).toBe('stable:values');
    });

    it('does not send absent platform values but preserves an explicit null', async () => {
        put.mockResolvedValue({ data: { editRevision: 5, values: [] }, headers: {} });

        await tokenRepository.saveTokenMutation(
            context,
            'token-1',
            {
                tokenName: 'surface.custom',
                kind: 'update',
                change: {
                    type: 'color',
                    values: { web: '#111111', ios: undefined, android: null },
                    enabled: true,
                },
            },
            4,
            1,
            {},
            'request-key',
        );

        const body = put.mock.calls[0][1] as { values: Array<{ platform: string; value: unknown }> };
        expect(body.values).toEqual([
            expect.objectContaining({ platform: 'web', value: '#111111' }),
            expect.objectContaining({ platform: 'android', value: null }),
        ]);
        expect(patch).not.toHaveBeenCalled();
    });

    it('patches only token definition fields explicitly selected by the editor', async () => {
        patch.mockResolvedValue({ data: {}, headers: {} });

        await tokenRepository.saveTokenMutation(
            context,
            'token-1',
            {
                tokenName: 'surface.custom',
                kind: 'update',
                definitionPatch: { description: 'Changed deliberately' },
                change: {
                    type: 'color',
                    values: { web: undefined, ios: undefined, android: undefined },
                    description: 'Changed deliberately',
                    enabled: true,
                },
            },
            4,
            8,
            {},
            'request-key',
        );

        expect(patch).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/tokens/token-1',
            { description: 'Changed deliberately' },
            { headers: { 'X-DS-Base-Revision': '8', 'Idempotency-Key': 'request-key:definition' } },
        );
        expect(put).not.toHaveBeenCalled();
    });

    it('deletes a token on the server and accepts its confirmed revision', async () => {
        remove.mockResolvedValue({
            data: { ok: true },
            headers: {
                'x-ds-mutation-metadata': JSON.stringify([
                    { entityType: 'token', entityId: 'token-1', revision: 7, warnings: [] },
                ]),
            },
        });

        const result = await tokenRepository.saveTokenMutation(
            context,
            'token-1',
            {
                tokenName: 'surface.default.accent',
                kind: 'delete',
                change: {
                    type: 'color',
                    values: { web: '#111111', ios: '#111111', android: '#111111' },
                    enabled: true,
                    deleted: true,
                },
            },
            4,
            6,
            {},
            'unused-for-delete',
        );

        expect(remove).toHaveBeenCalledWith('/api/projects/project-1/design-systems/ds-1/tokens/token-1', {
            headers: { 'X-DS-Base-Revision': '6', 'Idempotency-Key': 'unused-for-delete:delete' },
        });
        expect(result).toEqual({ tokenId: 'token-1', editRevision: 4, baseRevision: 7, valueBaseRevisions: {} });
        expect(put).not.toHaveBeenCalled();
        // Справочник токенов кешируется с `freshFor`: после удаления определения он сбрасывается адресно.
        expect(invalidateEditorResources).toHaveBeenCalledWith(['/api/projects/project-1/design-systems/ds-1/tokens']);
    });

    it('writes component edits to the configuration open in the editor', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/appearance-variations'))
                return Promise.resolve({
                    data: [
                        { id: 'axis-base', appearanceId: 'appearance', variationId: 'variation' },
                        { id: 'axis-copy', appearanceId: 'copy', variationId: 'variation' },
                    ],
                });
            return Promise.resolve({ data: [] });
        });
        patch.mockResolvedValue({ data: {}, headers: {} });
        const before: PendingComponentMutation['before'] = {
            defaultVariations: [{ variationID: 'variation', styleID: 'style-m' }],
            invariantProps: [],
            variations: [
                {
                    id: 'variation',
                    styles: [
                        { id: 'style-m', name: 'm', intersections: null, props: [] },
                        { id: 'style-l', name: 'l', intersections: null, props: [] },
                    ],
                },
            ],
        };
        const mutation: PendingComponentMutation = {
            componentName: 'Button#copy',
            appearanceId: 'copy',
            before,
            idempotencyKeys: {},
            after: { ...before, defaultVariations: [{ variationID: 'variation', styleID: 'style-l' }] },
        };
        const meta = {
            name: 'Button',
            description: '',
            serverBinding: { componentId: 'component', appearanceId: 'appearance' },
            sources: { api: [], variations: [], configs: [] },
        };

        await componentRepository.saveComponentMutation(context, meta, mutation, {});

        expect(get).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/variation-property-values/by-appearance/copy',
            expect.anything(),
        );
        expect(patch).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/appearance-variations/axis-copy',
            { defaultStyleId: 'style-l' },
            expect.anything(),
        );
    });

    it('edits the invariant of the open configuration, not the same invariant of another one', async () => {
        get.mockImplementation((url: string) => {
            if (url.includes('/invariant-property-values/by-component/'))
                return Promise.resolve({
                    data: [
                        {
                            id: 'value-copy',
                            propertyId: 'focus',
                            appearanceId: 'copy',
                            tokenId: null,
                            value: '#111111',
                            adjustment: null,
                            stateSetId: 'empty',
                        },
                        {
                            id: 'value-base',
                            propertyId: 'focus',
                            appearanceId: 'appearance',
                            tokenId: null,
                            value: '#000000',
                            adjustment: null,
                            stateSetId: 'empty',
                        },
                    ],
                });
            if (url.endsWith('/state-sets')) return Promise.resolve({ data: [{ id: 'empty', stateIds: [] }] });
            return Promise.resolve({ data: [] });
        });
        patch.mockResolvedValue({ data: {}, headers: {} });
        const before: PendingComponentMutation['before'] = {
            defaultVariations: [],
            invariantProps: [{ id: 'focus', value: '#111111' }],
            variations: [],
        };
        const mutation: PendingComponentMutation = {
            componentName: 'Button#copy',
            appearanceId: 'copy',
            before,
            idempotencyKeys: {},
            after: { ...before, invariantProps: [{ id: 'focus', value: '#222222' }] },
        };
        const meta = {
            name: 'Button',
            description: '',
            serverBinding: { componentId: 'component', appearanceId: 'appearance' },
            sources: { api: [], variations: [], configs: [] },
        };

        await componentRepository.saveComponentMutation(context, meta, mutation, {});

        expect(patch).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/invariant-property-values/value-copy',
            expect.objectContaining({ value: '#222222' }),
            expect.anything(),
        );
        expect(patch).not.toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/invariant-property-values/value-base',
            expect.anything(),
            expect.anything(),
        );
    });

    it('replays the original axis-link body after partial success and recovery', async () => {
        const links: unknown[] = [];
        get.mockImplementation((url: string) => {
            if (url.endsWith('/appearance-variations'))
                return Promise.resolve({
                    data: [{ id: 'axis', appearanceId: 'appearance', variationId: 'variation' }],
                });
            if (url.endsWith('/appearance-variation-values')) return Promise.resolve({ data: [...links] });
            return Promise.resolve({ data: [] });
        });
        post.mockImplementation(async (url: string, body: unknown) => {
            if (url.endsWith('/styles'))
                return { data: { id: `${(body as { name: string }).name}-server` }, headers: {} };
            links.push(body);
            return { data: { id: `link-${(body as { styleId: string }).styleId}`, ...(body as object) }, headers: {} };
        });
        patch.mockRejectedValueOnce(new Error('offline')).mockResolvedValue({ data: {}, headers: {} });
        const before: PendingComponentMutation['before'] = {
            defaultVariations: [],
            invariantProps: [],
            variations: [{ id: 'variation', styles: [] }],
        };
        const mutation: PendingComponentMutation = {
            componentName: 'Button',
            before,
            idempotencyKeys: {},
            after: {
                ...before,
                defaultVariations: [{ variationID: 'variation', styleID: 'local-style' }],
                variations: [
                    {
                        id: 'variation',
                        styles: [
                            { id: 'local-style', name: 'm', intersections: null, props: [] },
                            { id: 'local-style-2', name: 'l', intersections: null, props: [] },
                        ],
                    },
                ],
            },
        };
        const meta = {
            name: 'Button',
            description: '',
            serverBinding: { componentId: 'component', appearanceId: 'appearance' },
            sources: { api: [], variations: [], configs: [] },
        };
        await expect(componentRepository.saveComponentMutation(context, meta, mutation, {})).rejects.toThrow('offline');
        const recovered: PendingComponentMutation = JSON.parse(JSON.stringify(mutation));
        await componentRepository.saveComponentMutation(context, meta, recovered, {});
        const requests = post.mock.calls.filter(([url]) => String(url).endsWith('/appearance-variation-values'));
        expect(requests).toHaveLength(4);
        expect(requests[0][1]).toEqual({ appearanceVariationId: 'axis', styleId: 'm-server', position: 0 });
        expect(requests[1][1]).toEqual({ appearanceVariationId: 'axis', styleId: 'l-server', position: 1 });
        expect(requests[2][1]).toEqual(requests[0][1]);
        expect(requests[2][2]).toEqual(requests[0][2]);
        expect(requests[3][1]).toEqual(requests[1][1]);
    });

    it('uses recovered server style IDs across creation, editing, property removal and style removal', async () => {
        let links: Array<{ id: string; appearanceVariationId: string; styleId: string; position: number }> = [];
        let values: Array<{ id: string; propertyId: string; styleId: string; stateSetId: string; value: string }> = [];
        get.mockImplementation(async (url: string) => {
            if (url.endsWith('/appearance-variations'))
                return { data: [{ id: 'axis', appearanceId: 'appearance', variationId: 'variation' }] };
            if (url.endsWith('/appearance-variation-values')) return { data: links };
            if (url.includes('/variation-property-values/by-appearance/')) return { data: values };
            if (url.endsWith('/state-sets')) return { data: [{ id: 'empty-set', stateIds: [] }] };
            return { data: [] };
        });
        post.mockImplementation(async (url: string, body: Record<string, unknown>) => {
            if (url.endsWith('/styles')) return { data: { id: 'server-style' }, headers: {} };
            if (url.endsWith('/appearance-variation-values')) {
                links = [{ id: 'link', ...body } as (typeof links)[number]];
                return { data: links[0], headers: {} };
            }
            if (url.endsWith('/variation-property-values')) {
                values = [{ id: 'property-value', ...body } as (typeof values)[number]];
                return { data: values[0], headers: {} };
            }
            throw new Error(`Unexpected POST ${url}`);
        });
        patch.mockResolvedValue({ data: {}, headers: {} });
        remove.mockImplementation(async (url: string) => {
            if (url.endsWith('/property-value')) values = [];
            if (url.endsWith('/link')) links = [];
            return { data: {}, headers: {} };
        });
        const before: PendingComponentMutation['before'] = {
            defaultVariations: [],
            invariantProps: [],
            variations: [{ id: 'variation', styles: [] }],
        };
        const after: PendingComponentMutation['after'] = {
            ...before,
            defaultVariations: [{ variationID: 'variation', styleID: 'local-style' }],
            variations: [
                {
                    id: 'variation',
                    styles: [
                        { id: 'local-style', name: 'm', intersections: null, props: [{ id: 'width', value: 40 }] },
                    ],
                },
            ],
        };
        const meta = {
            name: 'Button',
            description: '',
            serverBinding: { componentId: 'component', appearanceId: 'appearance' },
            sources: { api: [], variations: [], configs: [] },
        };
        const created: PendingComponentMutation = { componentName: 'Button', before, after, idempotencyKeys: {} };
        const persistedAliases: Record<string, string>[] = [];
        await componentRepository.saveComponentMutation(context, meta, created, {}, () => {
            persistedAliases.push(structuredClone(created.styleAliases ?? {}));
        });
        expect(persistedAliases).toContainEqual({ 'local-style': 'server-style' });
        const recovered: PendingComponentMutation = JSON.parse(JSON.stringify(created));
        const edited = structuredClone(after);
        edited.variations[0].styles![0].props![0].value = 48;
        const serverBefore = structuredClone(after);
        serverBefore.variations[0].styles![0].id = 'server-style';
        serverBefore.defaultVariations[0].styleID = 'server-style';
        await componentRepository.saveComponentMutation(
            context,
            meta,
            {
                componentName: 'Button',
                before: serverBefore,
                after: edited,
                idempotencyKeys: {},
                styleAliases: recovered.styleAliases,
            },
            {},
        );
        expect(patch).toHaveBeenCalledWith(
            expect.stringMatching('/variation-property-values/property-value$'),
            { tokenId: null, value: '48', adjustment: null },
            expect.anything(),
        );
        const cleared = structuredClone(edited);
        cleared.variations[0].styles![0].props = [];
        await componentRepository.saveComponentMutation(
            context,
            meta,
            {
                componentName: 'Button',
                before: edited,
                after: cleared,
                idempotencyKeys: {},
                styleAliases: recovered.styleAliases,
            },
            {},
        );
        expect(remove).toHaveBeenCalledWith(
            expect.stringMatching('/variation-property-values/property-value$'),
            expect.anything(),
        );
        await componentRepository.saveComponentMutation(
            context,
            meta,
            {
                componentName: 'Button',
                before: cleared,
                after: before,
                idempotencyKeys: {},
                styleAliases: recovered.styleAliases,
            },
            {},
        );
        expect(remove).toHaveBeenCalledWith(
            expect.stringMatching('/appearance-variation-values/link$'),
            expect.anything(),
        );
        expect(remove).toHaveBeenCalledWith(expect.stringMatching('/styles/server-style$'), expect.anything());
        expect(remove.mock.calls.some(([url]) => String(url).endsWith('/local-style'))).toBe(false);
        expect(post.mock.calls.filter(([url]) => String(url).endsWith('/styles'))).toHaveLength(1);
    });

    it('autosaves a component property and default through their subject endpoints', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/appearance-variations'))
                return Promise.resolve({
                    data: [
                        {
                            id: 'axis-1',
                            appearanceId: 'appearance-1',
                            variationId: 'variation-1',
                            defaultStyleId: 'style-1',
                        },
                    ],
                });
            if (url.endsWith('/appearance-variation-values')) return Promise.resolve({ data: [] });
            if (url.includes('/invariant-property-values/by-component/')) return Promise.resolve({ data: [] });
            if (url.endsWith('/variation-property-values/by-appearance/appearance-1'))
                return Promise.resolve({
                    data: [
                        {
                            id: 'value-1',
                            propertyId: 'property-1',
                            appearanceId: 'appearance-1',
                            styleId: 'style-1',
                            tokenId: null,
                            value: '40',
                            adjustment: null,
                            stateSetId: 'empty-states',
                        },
                    ],
                });
            if (url.endsWith('/states')) return Promise.resolve({ data: [] });
            if (url.endsWith('/state-sets')) return Promise.resolve({ data: [{ id: 'empty-states', stateIds: [] }] });
            if (url.endsWith('/design-systems/ds-1/tokens')) return Promise.resolve({ data: [] });
            throw new Error(`Unexpected GET ${url}`);
        });
        patch.mockImplementation((url: string) =>
            Promise.resolve({
                data: {},
                headers: {
                    'x-ds-mutation-metadata': JSON.stringify(
                        url.endsWith('/variation-property-values/value-1')
                            ? [{ entityType: 'variation-property-value', entityId: 'value-1', revision: 5 }]
                            : [{ entityType: 'appearance-variation', entityId: 'axis-1', revision: 3 }],
                    ),
                },
            }),
        );
        const before = {
            defaultVariations: [{ variationID: 'variation-1', styleID: 'style-1' }],
            invariantProps: [],
            variations: [
                {
                    id: 'variation-1',
                    styles: [
                        {
                            id: 'style-1',
                            name: 'm',
                            intersections: null,
                            props: [{ id: 'property-1', value: 40 }],
                        },
                        { id: 'style-2', name: 'l', intersections: null, props: [] },
                    ],
                },
            ],
        };
        const after = structuredClone(before);
        after.defaultVariations[0].styleID = 'style-2';
        after.variations[0].styles[0].props[0].value = 48;

        const revisions = await componentRepository.saveComponentMutation(
            context,
            {
                name: 'Button',
                description: '',
                serverBinding: { componentId: 'component-1', appearanceId: 'appearance-1' },
                sources: { api: [], variations: [], configs: [] },
            },
            { componentName: 'Button', before, after, idempotencyKeys: {} },
            { 'appearance-variation:axis-1': 2, 'variation-property-value:value-1': 4 },
        );

        expect(patch).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/appearance-variations/axis-1',
            { defaultStyleId: 'style-2' },
            { headers: { 'X-DS-Base-Revision': '2' }, signal: expect.any(AbortSignal) },
        );
        expect(patch).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/variation-property-values/value-1',
            { tokenId: null, value: '48', adjustment: null },
            { headers: { 'X-DS-Base-Revision': '4' }, signal: expect.any(AbortSignal) },
        );
        expect(revisions['variation-property-value:value-1']).toBe(5);
        expect(post.mock.calls.some(([url]) => String(url).includes('/component-config/import'))).toBe(false);
    });

    it('keeps saving the other properties of the window when one icon is unknown, then reports it', async () => {
        const value = (id: string, propertyId: string, text: string) => ({
            id,
            propertyId,
            appearanceId: 'appearance-1',
            styleId: 'style-1',
            tokenId: null,
            value: text,
            adjustment: null,
            stateSetId: 'empty-states',
        });
        get.mockImplementation((url: string) => {
            if (url.endsWith('/appearance-variations'))
                return Promise.resolve({
                    data: [
                        {
                            id: 'axis-1',
                            appearanceId: 'appearance-1',
                            variationId: 'variation-1',
                            defaultStyleId: 'style-1',
                        },
                    ],
                });
            if (url.endsWith('/appearance-variation-values')) return Promise.resolve({ data: [] });
            if (url.includes('/invariant-property-values/by-component/')) return Promise.resolve({ data: [] });
            if (url.endsWith('/variation-property-values/by-appearance/appearance-1'))
                return Promise.resolve({
                    data: [value('icon-value', 'icon-property', 'add.outline.24'), value('size-value', 'size', '40')],
                });
            if (url.endsWith('/states')) return Promise.resolve({ data: [] });
            if (url.endsWith('/state-sets')) return Promise.resolve({ data: [{ id: 'empty-states', stateIds: [] }] });
            if (url.endsWith('/design-systems/ds-1/tokens')) return Promise.resolve({ data: [] });
            throw new Error(`Unexpected GET ${url}`);
        });
        const unknownIcon = { isAxiosError: true, response: { status: 400, data: { code: 'unknown_icon' } } };
        patch.mockImplementation((url: string) =>
            url.endsWith('/variation-property-values/icon-value')
                ? Promise.reject(unknownIcon)
                : Promise.resolve({
                      data: {},
                      headers: {
                          'x-ds-mutation-metadata': JSON.stringify([
                              { entityType: 'variation-property-value', entityId: 'size-value', revision: 5 },
                          ]),
                      },
                  }),
        );
        const before = {
            defaultVariations: [{ variationID: 'variation-1', styleID: 'style-1' }],
            invariantProps: [],
            variations: [
                {
                    id: 'variation-1',
                    styles: [
                        {
                            id: 'style-1',
                            name: 'm',
                            intersections: null,
                            props: [
                                { id: 'icon-property', value: 'add.outline.24' },
                                { id: 'size', value: 40 },
                            ],
                        },
                    ],
                },
            ],
        };
        const after = structuredClone(before);
        after.variations[0].styles[0].props[0].value = 'no.such.icon.16';
        after.variations[0].styles[0].props[1].value = 48;

        await expect(
            componentRepository.saveComponentMutation(
                context,
                {
                    name: 'Button',
                    description: '',
                    serverBinding: { componentId: 'component-1', appearanceId: 'appearance-1' },
                    sources: { api: [], variations: [], configs: [] },
                },
                { componentName: 'Button', before, after, idempotencyKeys: {} },
                { 'variation-property-value:icon-value': 1, 'variation-property-value:size-value': 4 },
            ),
        ).rejects.toBe(unknownIcon);

        expect(patch).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/variation-property-values/size-value',
            { tokenId: null, value: '48', adjustment: null },
            expect.anything(),
        );
    });

    it('keeps saving the other properties of the window when a state set is not supported, then reports it', async () => {
        const value = (id: string, propertyId: string, text: string) => ({
            id,
            propertyId,
            appearanceId: 'appearance-1',
            styleId: 'style-1',
            tokenId: null,
            value: text,
            adjustment: null,
            stateSetId: 'empty-states',
        });
        get.mockImplementation((url: string) => {
            if (url.endsWith('/appearance-variations'))
                return Promise.resolve({
                    data: [
                        {
                            id: 'axis-1',
                            appearanceId: 'appearance-1',
                            variationId: 'variation-1',
                            defaultStyleId: 'style-1',
                        },
                    ],
                });
            if (url.endsWith('/appearance-variation-values')) return Promise.resolve({ data: [] });
            if (url.includes('/invariant-property-values/by-component/')) return Promise.resolve({ data: [] });
            if (url.endsWith('/variation-property-values/by-appearance/appearance-1'))
                return Promise.resolve({
                    data: [value('icon-value', 'icon-property', 'add.outline.24'), value('size-value', 'size', '40')],
                });
            if (url.endsWith('/states')) return Promise.resolve({ data: [] });
            if (url.endsWith('/state-sets')) return Promise.resolve({ data: [{ id: 'empty-states', stateIds: [] }] });
            if (url.endsWith('/design-systems/ds-1/tokens')) return Promise.resolve({ data: [] });
            throw new Error(`Unexpected GET ${url}`);
        });
        const rejected = { isAxiosError: true, response: { status: 422, data: { error: 'states_not_supported' } } };
        patch.mockImplementation((url: string) =>
            url.endsWith('/variation-property-values/icon-value')
                ? Promise.reject(rejected)
                : Promise.resolve({
                      data: {},
                      headers: {
                          'x-ds-mutation-metadata': JSON.stringify([
                              { entityType: 'variation-property-value', entityId: 'size-value', revision: 5 },
                          ]),
                      },
                  }),
        );
        const before = {
            defaultVariations: [{ variationID: 'variation-1', styleID: 'style-1' }],
            invariantProps: [],
            variations: [
                {
                    id: 'variation-1',
                    styles: [
                        {
                            id: 'style-1',
                            name: 'm',
                            intersections: null,
                            props: [
                                { id: 'icon-property', value: 'add.outline.24' },
                                { id: 'size', value: 40 },
                            ],
                        },
                    ],
                },
            ],
        };
        const after = structuredClone(before);
        after.variations[0].styles[0].props[0].value = 'no.such.icon.16';
        after.variations[0].styles[0].props[1].value = 48;

        await expect(
            componentRepository.saveComponentMutation(
                context,
                {
                    name: 'Button',
                    description: '',
                    serverBinding: { componentId: 'component-1', appearanceId: 'appearance-1' },
                    sources: { api: [], variations: [], configs: [] },
                },
                { componentName: 'Button', before, after, idempotencyKeys: {} },
                { 'variation-property-value:icon-value': 1, 'variation-property-value:size-value': 4 },
            ),
        ).rejects.toBeInstanceOf(StateRejection);

        expect(patch).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/variation-property-values/size-value',
            { tokenId: null, value: '48', adjustment: null },
            expect.anything(),
        );
    });

    it('marks the existing editor read-only for a Viewer', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/projects/project-1'))
                return Promise.resolve({ data: { effectiveRole: 'viewer', status: 'active' } });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });
        const snapshot = await loadThemeEditor(context);
        expect(snapshot.parameters.readOnly).toBe(true);
    });

    it('loads a color token without values of the tenant as incomplete instead of failing', async () => {
        get.mockImplementation((url: string) => {
            if (url.endsWith('/design-systems/ds-1/tokens'))
                return Promise.resolve({
                    data: [
                        ...reply('tenant-1', '#111111')(url).data,
                        {
                            id: 'token-new',
                            designSystemId: 'ds-1',
                            name: 'text.default.highlight',
                            type: 'color',
                            displayName: 'textHighlight',
                            description: null,
                            enabled: true,
                        },
                    ],
                });
            return Promise.resolve(reply('tenant-1', '#111111')(url));
        });
        const snapshot = await loadThemeEditor(context);
        expect(snapshot.incompleteTokenIds).toEqual(['token-new']);
        expect(snapshot.parameters.effectiveRole).toBe('editor');
        const { DesignSystem } = await import('../controllers');
        const ds = DesignSystem.fromSnapshot({
            name: 'System',
            parameters: snapshot.parameters,
            themeData: snapshot.themeData,
            componentsData: snapshot.componentsData,
        });
        const built = ds.createThemeInstance({ includeExtraTokens: true });
        expect(built.getTokenValue('dark.text.default.highlight', 'color', 'web')).toBe('');
        expect(built.getTokenValue('light.surface.default.accent', 'color', 'web')).toBe('#111111');
    });

    it('passes versionId to every subject read and makes a historical snapshot read-only', async () => {
        get.mockImplementation((url: string) => Promise.resolve(reply('tenant-1', '#111111')(url)));
        const snapshot = await loadThemeEditor({ ...context, versionId: 'version-1' });
        const subjectCalls = get.mock.calls.filter(([url]) => !String(url).endsWith('/projects/project-1'));
        expect(subjectCalls.every(([, config]) => config.params.versionId === 'version-1')).toBe(true);
        expect(snapshot.parameters.readOnly).toBe(true);
    });

    it('uses addressed batches for full revert and the revision header for parameter revert', async () => {
        const change = {
            changeId: 'change-1',
            versionId: 'draft-1',
            entityType: 'token',
            entityId: 'token-1',
            operation: 'updated' as const,
            changedPaths: ['/name'],
            previousValue: { name: 'before' },
            currentValue: { name: 'after' },
            actorId: 'user-1',
            changedAt: '2026-01-01T00:00:00Z',
            editRevision: 4,
            parameterRevertSupported: true,
        };
        const page = { items: [], snapshot: 'draft-1/4', context: { draftId: 'draft-1', draftRevision: 4 } };
        get.mockResolvedValueOnce({ data: page });
        post.mockResolvedValueOnce({ data: { ok: true } });

        await expect(versionJournalRepository.listActions(context)).resolves.toEqual(page);
        await versionJournalRepository.revertChange(context, change);
        expect(post).toHaveBeenCalledWith(
            '/api/projects/project-1/design-systems/ds-1/changes/revert-by-address',
            {
                draftId: 'draft-1',
                targets: [{ entityType: 'token', entityId: 'token-1', expectedRevision: 4 }],
            },
            { headers: { 'Idempotency-Key': expect.any(String) } },
        );
        post.mockResolvedValueOnce({ data: { ok: true } });
        await versionJournalRepository.revertChange(context, change, ['/value/fontSize']);
        expect(post).toHaveBeenLastCalledWith(
            '/api/projects/project-1/design-systems/ds-1/changes/change-1/revert',
            { paths: ['/value/fontSize'] },
            { headers: { 'X-DS-Base-Revision': '4', 'Idempotency-Key': expect.any(String) } },
        );
        const calls = post.mock.calls.length;
        await expect(
            versionJournalRepository.revertChange(context, { ...change, parameterRevertSupported: undefined }, [
                '/value/fontSize',
            ]),
        ).rejects.toThrow('Сервер не подтвердил поддержку');
        expect(post).toHaveBeenCalledTimes(calls);

        post.mockResolvedValueOnce({ data: { ok: true } });
        await versionJournalRepository.revertChanges(context, [
            change,
            { ...change, changeId: 'change-2', entityId: 'token-2', editRevision: 7 },
        ]);
        expect(post).toHaveBeenLastCalledWith(
            '/api/projects/project-1/design-systems/ds-1/changes/revert-by-address',
            {
                draftId: 'draft-1',
                targets: [
                    { entityType: 'token', entityId: 'token-1', expectedRevision: 4 },
                    { entityType: 'token', entityId: 'token-2', expectedRevision: 7 },
                ],
            },
            { headers: { 'Idempotency-Key': expect.any(String) } },
        );
    });
});
