import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mkdtemp, rm, access, readFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { finalize, writeJSON } from './results.mjs';

const ids = [1, 2, 3].map((n) => 'a'.repeat(20) + '-' + n.toString(16).padStart(20, 'b'));
const report = (selected) => ({
    config: { version: '1.64.0' },
    errors: [],
    suites: [
        { specs: selected.map((id) => ({ id, tests: [{ status: 'expected', results: [{ status: 'passed' }] }] })) },
    ],
});
async function fixture(t, mode) {
    const directory = await mkdtemp(join(tmpdir(), 'dsb-finalize-'));
    t.after(() => rm(directory, { recursive: true, force: true }));
    await writeJSON(join(directory, 'input.json'), {
        mode,
        testedSha: 'b'.repeat(40),
        repository: 'owner/repo',
        runId: 1,
    });
    // JSON encoding of 0 is also the plain exit-status text expected by finalize.
    await writeJSON(join(directory, 'status.txt'), 0);
    await writeJSON(join(directory, 'discovery.json'), ids);
    await writeJSON(join(directory, 'filter.json'), { status: 'failed', failedTests: ids.slice(0, 2) });
    return directory;
}
for (const mode of ['full', 'failed']) {
    test(`${mode}: exact selection is accepted independent of order`, async (t) => {
        const directory = await fixture(t, mode);
        const selected = mode === 'full' ? ids : ids.slice(0, 2);
        await writeJSON(join(directory, 'product-report.json'), report([...selected].reverse()));
        await finalize(directory, '1.64.0');
        await access(join(directory, 'rerun/rerun-manifest.json'));
    });
    test(`${mode}: incomplete report rejects success and removes stale rerun data`, async (t) => {
        const directory = await fixture(t, mode);
        await writeJSON(join(directory, 'product-report.json'), report(mode === 'full' ? ids : ids.slice(0, 2)));
        await finalize(directory, '1.64.0');
        await writeJSON(join(directory, 'product-report.json'), report(ids.slice(0, 1)));
        await assert.rejects(finalize(directory, '1.64.0'));
        await assert.rejects(access(join(directory, 'rerun')));
        assert.match(await readFile(join(directory, 'summary.md'), 'utf8'), /Executed test IDs differ/);
    });
    test(`${mode}: unexpected IDs cannot replace selected tests`, async (t) => {
        const directory = await fixture(t, mode);
        const selected =
            mode === 'full' ? [...ids.slice(0, 2), 'c'.repeat(20) + '-' + 'd'.repeat(20)] : [ids[0], ids[2]];
        await writeJSON(join(directory, 'product-report.json'), report(selected));
        await assert.rejects(finalize(directory, '1.64.0'));
        await assert.rejects(access(join(directory, 'rerun')));
    });
    test(`${mode}: missing selection fails closed`, async (t) => {
        const directory = await fixture(t, mode);
        await writeJSON(join(directory, 'product-report.json'), report(ids));
        await rm(join(directory, mode === 'full' ? 'discovery.json' : 'filter.json'));
        await assert.rejects(finalize(directory, '1.64.0'));
        await assert.rejects(access(join(directory, 'rerun')));
    });
}
