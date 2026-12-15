import assert from 'node:assert/strict';
import { test } from 'node:test';
import { reportResults, validateManifest, validateDiscovery, redact, workflowPath } from './results.mjs';
import { dispatchInput, resolveSource } from './source.mjs';
import { validateCompose, localURL } from './stack.mjs';

const id = (n) => 'a'.repeat(20) + '-' + n.toString(16).padStart(20, 'b');
const sha = 'b'.repeat(40);
function report(statuses) {
    return {
        config: { version: '1.64.0' },
        errors: [],
        suites: [
            {
                specs: statuses.map((status, n) => ({
                    id: id(n),
                    tests: [
                        {
                            status,
                            results: [
                                {
                                    status:
                                        status === 'unexpected'
                                            ? 'failed'
                                            : status === 'skipped'
                                              ? 'skipped'
                                              : 'passed',
                                },
                            ],
                        },
                    ],
                })),
            },
        ],
    };
}
function run(n = 1, attempt = 1) {
    return {
        id: n,
        run_attempt: attempt,
        path: workflowPath,
        repository: { full_name: 'owner/repo' },
        head_sha: sha,
        workflow_id: 7,
        event: 'workflow_dispatch',
        status: 'completed',
    };
}
function manifest(n = 1, mode = 'full', source = null) {
    return {
        schemaVersion: 1,
        repository: 'owner/repo',
        workflow: workflowPath,
        runId: n,
        attempt: 1,
        testedSha: sha,
        playwrightVersion: '1.64.0',
        mode,
        source,
        failedTests: [id(0)],
    };
}
test('результаты отделяют flaky, пропуски и прерывания от окончательных падений', () => {
    const data = report(['unexpected', 'flaky', 'expected', 'skipped', 'unexpected']);
    data.suites[0].specs[4].tests[0].results[0].status = 'interrupted';
    const result = reportResults(data);
    assert.deepEqual(result.failedTests, [id(0)]);
    assert.deepEqual(result.counts, { passed: 1, failed: 1, flaky: 1, skipped: 1, interrupted: 1 });
    assert.throws(() => reportResults({ suites: [], errors: [] }));
});
test('проверка manifest отклоняет несовместимые метаданные и неполный прогон', () => {
    const data = report(['unexpected']);
    assert.equal(validateManifest(manifest(), data, run(), 'owner/repo').testedSha, sha);
    for (const patch of [
        { schemaVersion: 2 },
        { repository: 'other/repo' },
        { workflow: 'other.yml' },
        { runId: 2 },
        { attempt: 2 },
        { testedSha: 'c'.repeat(40) },
        { playwrightVersion: '1.63.0' },
        { failedTests: [] },
    ]) {
        assert.throws(() => validateManifest({ ...manifest(), ...patch }, data, run(), 'owner/repo'));
    }
    assert.throws(() => validateManifest(manifest(), data, { ...run(), status: 'in_progress' }, 'owner/repo'));
    data.errors.push({ message: 'worker failure' });
    assert.throws(() => validateManifest(manifest(), data, run(), 'owner/repo'));
    data.errors = [];
    data.suites[0].specs[0].tests[0].results[0].status = 'interrupted';
    assert.throws(() => validateManifest(manifest(), data, run(), 'owner/repo'));
});
test('discovery запрещает пустую выборку, неизвестный ID и другую версию', () => {
    assert.deepEqual(validateDiscovery([id(0), id(1)], manifest(), '1.64.0'), [id(0)]);
    assert.throws(() => validateDiscovery([id(0)], { ...manifest(), failedTests: [] }, '1.64.0'));
    assert.throws(() => validateDiscovery([id(1)], manifest(), '1.64.0'));
    assert.throws(() => validateDiscovery([id(0)], manifest(), '1.65.0'));
});
test('входы dispatch проверяются до доступа к API и Docker', () => {
    assert.equal(dispatchInput({}).mode, 'full');
    assert.equal(dispatchInput({ E2E_MODE: 'failed', E2E_SOURCE_RUN_ID: '12' }).sourceRunId, 12);
    for (const env of [
        { E2E_MODE: 'invalid' },
        { E2E_MODE: 'failed' },
        { E2E_SOURCE_RUN_ID: '1' },
        { E2E_MODE: 'failed', E2E_SOURCE_RUN_ID: '../1' },
        { E2E_MODE: 'failed', E2E_SOURCE_RUN_ID: '1', E2E_SOURCE_ATTEMPT: '0' },
    ]) {
        assert.throws(() => dispatchInput(env));
    }
});
test('цепочка повторов сохраняет SHA и точную выборку исходного полного запуска', async () => {
    const api = async (path) => {
        const n = Number(path.match(/runs\/(\d+)/u)[1]);
        return { ...run(n), head_sha: n === 1 ? sha : 'c'.repeat(40) };
    };
    const artifacts = async (n) => ({
        manifest: manifest(n, n === 1 ? 'full' : 'failed', n === 1 ? null : { runId: n - 1, attempt: 1 }),
        report: report(['unexpected']),
    });
    const options = { repository: 'owner/repo', workflowId: 7, sourceRunId: 3, sourceAttempt: 1 };
    assert.equal((await resolveSource(options, api, artifacts)).testedSha, sha);
    await assert.rejects(resolveSource({ ...options, workflowId: 8 }, api, artifacts));
    await assert.rejects(
        resolveSource(options, api, async (n) => ({
            ...(await artifacts(n)),
            manifest: manifest(n, 'failed', { runId: n, attempt: 1 }),
        })),
    );
    await assert.rejects(
        resolveSource(options, api, async () => {
            throw new Error('Artifact expired');
        }),
    );
});
test('выбирается последняя завершённая попытка, а явная незавершённая отклоняется', async () => {
    const options = { repository: 'owner/repo', workflowId: 7, sourceRunId: 1, sourceAttempt: null };
    const api = async (path) => (path.endsWith('/attempts/1') ? run() : { ...run(1, 2), status: 'in_progress' });
    const artifact = async () => ({ manifest: manifest(), report: report(['unexpected']) });
    assert.equal((await resolveSource(options, api, artifact)).attempt, 1);
    await assert.rejects(resolveSource({ ...options, sourceAttempt: 2 }, api, artifact));
});
test('логи скрывают OAuth credentials и JWT', () => {
    const result = redact('Bearer abc access_token=secret refresh_token="refresh" password=local eyJabc.xyz.signature');
    for (const secret of ['abc ', 'secret', '"refresh"', '=local', 'eyJabc']) assert(!result.includes(secret));
});
test('локальные адреса отклоняют удалённый стенд и credentials', () => {
    localURL('http://localhost:9000/plugin/');
    for (const url of ['https://dev.example.com', 'http://user:pass@localhost', 'http://localhost/?secret=1'])
        assert.throws(() => localURL(url));
    assert.throws(() => validateCompose({ name: 'other' }, 'dsb-e2e-1-1'));
});

test('готовность не допускает недоступный сервис, учётку, плагин или пустые иконки', async () => {
    const { ready } = await import('./stack.mjs');
    const original = globalThis.fetch;
    function mock(fail) {
        return async (input, options) => {
            const url = new URL(input);
            let data = {};
            const username = options?.body?.get('username');
            if (url.pathname === '/auth/token') {
                if (fail === username) return new Response('', { status: 503 });
                const claim = {
                    sub: username,
                    realm_access: { roles: username === 'admin@example.com' ? ['system_admin'] : [] },
                };
                data = {
                    access_token: `eyJ.${Buffer.from(JSON.stringify(claim)).toString('base64url')}.signature`,
                    refresh_token: 'control-refresh',
                };
            } else if (url.pathname === '/api/projects')
                data = [{ id: 'control', ownerUserId: 'admin@example.com', status: 'active' }];
            else if (url.pathname.endsWith('/plugin')) data = { pluginUrl: 'http://localhost:9000/plugin/' };
            else if (url.pathname.endsWith('preview-plugin.json')) data = { coreRelease: { version: '1.0.0' } };
            else if (url.pathname.endsWith('/icons'))
                data = {
                    source: {},
                    assetsBaseUrl: 'http://localhost:9000/icons/',
                    icons: fail === 'empty-icons' ? [] : ['control'],
                };
            if (fail === url.pathname) return new Response('', { status: 503 });
            return new Response(JSON.stringify(data), { headers: { 'content-type': 'application/json' } });
        };
    }
    try {
        globalThis.fetch = mock(null);
        await ready();
        for (const fail of [
            '/ready',
            'user@example.com',
            'user2@example.com',
            '/api/projects/control/design-systems/catalog/compose-preview/plugin',
            '/api/projects/control/design-systems/catalog/web-preview/plugin',
            '/plugin/preview-plugin.json',
            'empty-icons',
        ]) {
            globalThis.fetch = mock(fail);
            await assert.rejects(ready(), undefined, fail);
        }
    } finally {
        globalThis.fetch = original;
    }
});
