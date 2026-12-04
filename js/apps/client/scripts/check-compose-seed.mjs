/** Запускает настоящий браузер с API из отдельного контура; credentials только в памяти. */
import { chromium } from '@playwright/test';
import { createServer } from 'vite';
import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { freemem, totalmem } from 'node:os';
import { finishDiagnostics } from './seed-browser-diagnostics.mjs';

const required = (key) => {
    if (!process.env[key]) throw new Error(`Missing ${key}`);
    return process.env[key];
};
const gateway = required('DSB_SEED_GATEWAY');
const report = required('DSB_SEED_REPORT');
const log = [];
const server = await createServer({
    configFile: false,
    cacheDir: resolve(report, 'vite-cache'),
    define: {
        'process.env': {},
        'import.meta.env.VITE_COMPONENT_EDITOR_ENABLED': JSON.stringify('true'),
        'import.meta.env.VITE_API_GATEWAY_URL': JSON.stringify(''),
    },
    server: {
        host: '127.0.0.1', port: 0, hmr: false, watch: null,
        proxy: Object.fromEntries(['/api', '/realms', '/auth'].map((path) => [path, { target: gateway, changeOrigin: true }])),
    },
});
let browser;
let page;
let primaryError;
const resources = [];
const active = new Map();
const memory = [];
const memorySample = async (phase) => {
    memory.push({ phase, at: new Date().toISOString(), free: freemem(), total: totalmem(),
        linux: await readFile('/proc/meminfo', 'utf8').catch(() => undefined) });
};
// Без query/hash, заголовков и тел запросов; обращения к API/auth не записываем.
const resourceUrl = (raw) => {
    const url = new URL(raw);
    if (!['http:', 'https:'].includes(url.protocol) || /^\/(api|auth|realms)(\/|$)/.test(url.pathname)) return;
    return url.origin + url.pathname;
};
const session = JSON.parse(required('DSB_SEED_SESSION'));
const safeJson = (value) => [session.access_token, session.refresh_token].filter(Boolean)
    .reduce((text, token) => text.replaceAll(token, '[redacted]'), JSON.stringify(value, null, 2));
const onDiagnosticError = (stage, error) => console.error(safeJson({ diagnosticError: stage, message: error.message }));
try {
    await memorySample('before-browser');
    await server.listen();
    browser = await chromium.launch({ args: ['--enable-unsafe-swiftshader'] });
    page = await browser.newPage();
    page.on('crash', () => log.push({ type: 'crash', message: 'Page renderer crashed' }));
    page.on('request', (request) => {
        const url = resourceUrl(request.url());
        if (!url) return;
        const entry = { url, resourceType: request.resourceType(), startedAt: Date.now() };
        resources.push(entry); active.set(request, entry);
    });
    page.on('response', (response) => {
        const entry = active.get(response.request());
        if (entry) entry.status = response.status();
    });
    const finish = (request, failed) => {
        const entry = active.get(request);
        if (!entry) return;
        entry.elapsedMs = Date.now() - entry.startedAt;
        entry.failed = failed;
        if (failed) entry.failure = request.failure()?.errorText;
        active.delete(request);
    };
    page.on('requestfinished', (request) => finish(request, false));
    page.on('requestfailed', (request) => finish(request, true));
    page.on('console', (message) => log.push({ type: message.type(), message: message.text() }));
    page.on('pageerror', (error) => log.push({ type: 'error', message: error.message }));
    await page.goto(server.resolvedUrls.local[0] + 'tests/seed/index.html');
    await page.waitForFunction(() => typeof window.checkComposeSeed === 'function', undefined, { timeout: 60_000 });
    try {
        const results = await page.evaluate(async ({ context, session, preview, matrix }) =>
            window.checkComposeSeed(context, session, preview, matrix), {
                context: JSON.parse(required('DSB_SEED_CONTEXT')),
                session,
                preview: JSON.parse(required('DSB_SEED_PREVIEW')),
                matrix: JSON.parse(await readFile(required('DSB_SEED_MATRIX'), 'utf8')),
            });
        await writeFile(resolve(report, 'browser-results.json'), safeJson(results));
    } catch (error) {
        let results = [];
        await finishDiagnostics([
            ['failed-results', async () => { results = await page.evaluate(() => window.seedResults ?? []); }],
            ['write-results', () => writeFile(resolve(report, 'browser-results.json'), safeJson(results))],
            ['screenshot', () => page.screenshot({ path: resolve(report, 'browser-failure.png'), timeout: 5_000 })],
            ['failure-memory', () => memorySample('failure')],
        ], { primaryError: error, onError: onDiagnosticError });
        throw error;
    }
} catch (error) {
    primaryError = error;
    throw error;
} finally {
    // Только безопасные поля, без headers/body/query и network trace.
    let protocol;
    await finishDiagnostics([
        ['protocol', async () => { protocol = await page?.evaluate(() => window.seedDiagnostics ?? null); }],
        ['memory', () => memorySample('end')],
        ['resources', () => writeFile(resolve(report, 'browser-diagnostics.json'), safeJson({ protocol, resources,
            pending: [...active.values()], memory }))],
        ['console', () => writeFile(resolve(report, 'browser-console.json'), safeJson(log))],
        ['browser-close', () => browser?.close()],
        ['server-close', () => server.close()],
    ], { primaryError, onError: onDiagnosticError });
}
