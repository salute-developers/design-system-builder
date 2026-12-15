// Реальный Playwright: контроль отчётов/retry/last-failed без браузера и приложения.
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { mkdtemp, writeFile, rm, mkdir, copyFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import { readJSON, writeJSON, reportResults, validateDiscovery } from './results.mjs';

const here = dirname(fileURLToPath(import.meta.url));
const client = resolve(process.argv[2] ?? join(here, '../..'));
const require = createRequire(join(client, 'package.json'));
const entry = require.resolve('@playwright/test');
const cli = join(dirname(require.resolve('@playwright/test/package.json')), 'cli.js');
const version = require('playwright/package.json').version;
const retained = process.argv[3] ? resolve(process.argv[3]) : null;
const directory = retained ?? (await mkdtemp(join(tmpdir(), 'dsb-playwright-control-')));
if (retained) await mkdir(directory);
try {
    const report = join(directory, 'report.json');
    const filter = join(directory, 'last-run.json');
    const discovery = join(directory, 'discovery.json');
    const config = join(directory, 'playwright.config.cjs');
    await writeFile(
        config,
        `module.exports = ${JSON.stringify({ testDir: directory, testMatch: '*.spec.cjs', workers: 1, retries: 1, outputDir: join(directory, 'results'), reporter: [['json', { outputFile: report }]] })};`,
    );
    await writeFile(
        join(directory, 'control.spec.cjs'),
        `const {test,expect}=require(${JSON.stringify(entry)});
test('permanent failure',()=>expect(1).toBe(2));
test('flaky retry',({},info)=>expect(info.retry).toBe(1));
test('stable',()=>expect(1).toBe(1));`,
    );
    const invoke = (args, expected) => {
        const result = spawnSync(process.execPath, [cli, 'test', '-c', config, ...args], {
            cwd: directory,
            env: { ...process.env, CI: 'true', PLAYWRIGHT_LAST_RUN_OUTPUT_FILE: filter, E2E_DISCOVERY_FILE: discovery },
            encoding: 'utf8',
            timeout: 120_000,
        });
        assert.equal(result.status, expected, result.stderr + result.stdout);
    };
    invoke(['--list', '--reporter=' + join(here, 'discovery-reporter.mjs')], 0);
    const ids = await readJSON(discovery);
    assert.equal(ids.length, 3);
    invoke(['--workers=1', '--retries=1'], 1);
    const full = reportResults(await readJSON(report));
    await copyFile(report, join(directory, 'full-report.json'));
    assert.deepEqual(full.counts, { passed: 1, failed: 1, flaky: 1, skipped: 0, interrupted: 0 });
    const selected = validateDiscovery(ids, { playwrightVersion: version, failedTests: full.failedTests }, version);
    await writeJSON(filter, { status: 'failed', failedTests: selected });
    invoke(['--last-failed', '--workers=1', '--retries=1'], 1);
    const replay = reportResults(await readJSON(report));
    await copyFile(report, join(directory, 'replay-report.json'));
    assert.deepEqual(replay.allIds, full.failedTests);
    assert.equal(replay.counts.failed, 1);
    console.log(`Playwright ${version}: 3 теста, passed=1, flaky=1, failed=1; повторил только 1 failed`);
} finally {
    if (!retained) await rm(directory, { recursive: true, force: true });
}
