/** Запускает настоящий браузер с API из отдельного контура; credentials только в памяти. */
import { chromium } from '@playwright/test';
import { createServer } from 'vite';
import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';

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
try {
    await server.listen();
    browser = await chromium.launch({ args: ['--enable-unsafe-swiftshader'] });
    const page = await browser.newPage();
    page.on('console', (message) => log.push({ type: message.type(), message: message.text() }));
    page.on('pageerror', (error) => log.push({ type: 'error', message: error.message }));
    await page.goto(server.resolvedUrls.local[0] + 'tests/seed/index.html');
    await page.waitForFunction(() => typeof window.checkComposeSeed === 'function', undefined, { timeout: 60_000 });
    try {
        const results = await page.evaluate(async ({ context, session, preview, matrix }) =>
            window.checkComposeSeed(context, session, preview, matrix), {
                context: JSON.parse(required('DSB_SEED_CONTEXT')),
                session: JSON.parse(required('DSB_SEED_SESSION')),
                preview: JSON.parse(required('DSB_SEED_PREVIEW')),
                matrix: JSON.parse(await readFile(required('DSB_SEED_MATRIX'), 'utf8')),
            });
        await writeFile(resolve(report, 'browser-results.json'), JSON.stringify(results, null, 2));
    } catch (error) {
        const results = await page.evaluate(() => window.seedResults ?? []).catch(() => []);
        await writeFile(resolve(report, 'browser-results.json'), JSON.stringify(results, null, 2));
        await page.screenshot({ path: resolve(report, 'browser-failure.png') }).catch(() => {});
        throw error;
    }
} finally {
    // Не сохраняем network trace: там могут присутствовать access tokens.
    const token = JSON.parse(required('DSB_SEED_SESSION')).access_token;
    await writeFile(resolve(report, 'browser-console.json'), JSON.stringify(log).replaceAll(token, '[redacted]'));
    await browser?.close();
    await server.close();
}
