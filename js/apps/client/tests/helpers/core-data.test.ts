import assert from 'node:assert/strict';
import { test } from 'node:test';
import { selectWebCore } from './core-data.ts';
import type { Session } from './authentication.ts';

const session = { accessToken: 'unit-test-token' } as Session;
const root = 'http://localhost/api/projects/project/design-systems/system';

test('Web Core fallback pins the discovered release with the current draft and revision', async (context) => {
    const calls: Array<{ url: string; method: string; body: unknown }> = [];
    context.mock.method(globalThis, 'fetch', async (url: string, options: RequestInit) => {
        calls.push({ url, method: options.method!, body: options.body ? JSON.parse(String(options.body)) : undefined });
        if (options.method === 'PUT')
            return Response.json({ context: { coreReleases: [{ releaseId: 'release', platform: 'web' }] } });
        if (url.endsWith('/core-settings'))
            return Response.json({ context: { designSystemId: 'system', draftId: 'draft', coreSelectionRevision: 7 } });
        return Response.json(
            new URL(url).searchParams.get('channel') === 'stable' ? [] : [{ releaseId: 'release', platform: 'web' }],
        );
    });
    await selectWebCore(root, 'system', session);
    assert.equal(calls.length, 4);
    assert.ok(calls.every((call) => call.url.startsWith(root + '/')));
    assert.deepEqual(calls.at(-1), {
        url: root + '/core-settings/web',
        method: 'PUT',
        body: { channel: 'dev', releaseId: 'release', expectedDraftId: 'draft', expectedCoreSelectionRevision: 7 },
    });
});

test('Web Core selection rejects a foreign system before issuing any writes', async (context) => {
    const methods: string[] = [];
    context.mock.method(globalThis, 'fetch', async (_url: string, options: RequestInit) => {
        methods.push(options.method!);
        return Response.json({ context: { designSystemId: 'foreign', draftId: 'draft', coreSelectionRevision: 0 } });
    });
    await assert.rejects(() => selectWebCore(root, 'system', session));
    assert.deepEqual(methods, ['GET']);
});
