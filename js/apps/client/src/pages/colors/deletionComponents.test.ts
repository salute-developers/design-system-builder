import { expect, it, vi } from 'vitest';

const { get, post } = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn() }));
vi.mock('../../api/http', () => ({ http: { get, post } }));

import { deletionReads } from './deletionComponents';

it('checks an unused color with one scoped request even with 12 components and 48 variation axes', async () => {
    const components = Array.from({ length: 12 }, (_, index) => ({
        id: String(index),
        name: 'Component' + index,
        platform: 'web',
    }));
    const root = '/api/projects/project/design-systems/system';
    get.mockImplementation(async (url: string) => {
        if (url.endsWith('/color-token-usages')) return { data: { components: [] } };
        if (url.endsWith('/design-system-components'))
            return { data: components.map(({ id }) => ({ designSystemId: 'system', componentId: id })) };
        if (url.endsWith('/components')) return { data: components };
        if (url.endsWith('/variations'))
            return {
                data: Array.from({ length: 4 }, (_, i) => ({
                    id: url.split('/').at(-2) + '-axis-' + i,
                    name: 'axis' + i,
                })),
            };
        return { data: [] };
    });
    post.mockResolvedValue({
        data: {
            components: components.map(({ name }) => ({
                componentName: name,
                styleName: 'default',
                config: { defaults: [], variations: [], invariants: {} },
            })),
        },
    });
    const context = { projectId: 'project', designSystemId: 'system', tenantId: 'tenant', versionId: 'version' };
    const usages = await deletionReads.load(context, new AbortController().signal, { tokenId: 'token' });
    expect(get.mock.calls.length + post.mock.calls.length).toBe(1);
    expect(get).toHaveBeenCalledWith(
        root + '/color-token-usages',
        expect.objectContaining({
            params: { versionId: 'version', tokenId: 'token' },
        }),
    );
    expect(usages).toEqual([]);
});
