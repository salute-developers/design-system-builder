import { afterEach, expect, it, vi } from 'vitest';

import { http } from '../../api/http';
import { readCardTool } from './readCardTool';

const read = (name: string, args: Record<string, unknown>) => readCardTool({
    projectId: 'p', designSystemId: 'ds', listFilters: {}, signal: new AbortController().signal, name, args,
});

afterEach(() => vi.restoreAllMocks());

it('reads Android token bindings from the selected project, design system and publication', async () => {
    const platform = 'android-view';
    const publicationId = 'pub';
    const context = { designSystemId: 'ds', publicationId, platform };
    const items = [{ publicationId, platform }];
    const binding = { id: 'b1', kind: 'token', subject: 'tokens.round.m', platform };
    const listContext = { designSystemId: 'ds' };
    const get = vi.spyOn(http, 'get').mockResolvedValueOnce({
        data: { items }, headers: { 'x-ds-read-context': JSON.stringify(listContext) },
    })
        .mockResolvedValueOnce({ data: { items: [binding] }, headers: { 'x-ds-read-context': JSON.stringify(context) } })
        .mockResolvedValueOnce({ data: binding, headers: { 'x-ds-read-context': JSON.stringify(context) } });
    expect(await read('documentation_publications_list', { platform, version: '1.0' })).toEqual({ data: { items }, context: listContext });
    expect(get).toHaveBeenNthCalledWith(1, '/api/projects/p/documentation/publications', expect.objectContaining({
        params: { platform, designSystemId: 'ds', version: '1.0', limit: 1 },
    }));
    expect(await read('code_binding_search', { platform, publicationId, kind: 'token', subject: binding.subject }))
        .toEqual({ data: { items: [binding] }, context });
    expect(await read('code_binding_get', { platform, publicationId, bindingId: 'b1', detail: 'full' }))
        .toEqual({ data: binding, context });
    expect(get.mock.calls.map(([url]) => url)).toEqual([
        '/api/projects/p/documentation/publications',
        '/api/projects/p/documentation/publications/pub/bindings',
        '/api/projects/p/documentation/publications/pub/bindings/b1',
    ]);
});

it('withholds bindings from another design system and rejects unsupported tool names', async () => {
    const platform = 'android-view';
    const get = vi.spyOn(http, 'get').mockResolvedValue({
        data: {}, headers: { 'x-ds-read-context': JSON.stringify({ designSystemId: 'other', platform, publicationId: 'pub' }) },
    });
    await expect(read('code_binding_get', { platform, publicationId: 'pub', bindingId: 'b1', detail: 'full' })).rejects.toThrow();
    await expect(read('token_update', { platform, publicationId: 'pub' })).rejects.toThrow();
    expect(get).toHaveBeenCalledTimes(1);
});
