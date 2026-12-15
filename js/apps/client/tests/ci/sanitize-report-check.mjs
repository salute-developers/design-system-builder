// Generate a real HTML report, sanitize its data, then open the viewer in Chromium.
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { mkdtemp, writeFile, readFile, readdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve, dirname, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import { createServer } from 'node:http';
import { once } from 'node:events';

const here = dirname(fileURLToPath(import.meta.url));
const require = createRequire(join(resolve(process.argv[2] ?? join(here, '../..')), 'package.json'));
const cli = join(dirname(require.resolve('@playwright/test/package.json')), 'cli.js');
const { chromium } = require('playwright');
const directory = await mkdtemp(join(tmpdir(), 'dsb-report-viewer-'));
const run = (program, args, options = {}) => {
    const result = spawnSync(program, args, { encoding: 'utf8', timeout: 120_000, ...options });
    assert.equal(result.status, 0, result.stderr + result.stdout);
};
let browser, server;
try {
    const raw = join(directory, 'raw');
    const safe = join(directory, 'safe');
    const config = join(directory, 'playwright.config.cjs');
    await writeFile(
        config,
        `module.exports=${JSON.stringify({
            testDir: directory,
            testMatch: '*.spec.cjs',
            workers: 1,
            outputDir: join(directory, 'results'),
            reporter: [['html', { outputFolder: join(raw, 'html'), open: 'never' }]],
        })};`,
    );
    await writeFile(join(directory, 'credentials.json'), JSON.stringify({ password: 'sentinel-secret' }));
    await writeFile(
        join(directory, 'control.spec.cjs'),
        `const {test}=require(${JSON.stringify(require.resolve('@playwright/test'))});
        test('sanitized report renders',async({},info)=>{await info.attach('credentials',{path:${JSON.stringify(join(directory, 'credentials.json'))},contentType:'application/json'});});`,
    );
    run(process.execPath, [cli, 'test', '-c', config], { env: { ...process.env, CI: 'true' } });
    run(process.argv[3] ?? 'python3', [join(here, 'sanitize.py'), raw, safe]);
    const original = await readFile(join(raw, 'html/index.html'), 'utf8');
    const cleaned = await readFile(join(safe, 'html/index.html'), 'utf8');
    const modules = (html) =>
        [...html.matchAll(/<script\b[^>]*type="module"[^>]*>([\s\S]*?)<\/script>/gu)].map((match) => match[1]);
    assert(modules(original).length > 0);
    assert.deepEqual(modules(cleaned), modules(original));
    for (const script of modules(cleaned)) run(process.execPath, ['--check', '--input-type=module'], { input: script });
    const attachments = await readdir(join(safe, 'html/data'));
    assert(attachments.length > 0);
    for (const name of attachments)
        assert(!(await readFile(join(safe, 'html/data', name), 'utf8')).includes('sentinel-secret'));
    const webRoot = join(safe, 'html');
    server = createServer(async (request, response) => {
        try {
            const pathname = new URL(request.url, 'http://localhost').pathname;
            const file = resolve(webRoot, '.' + decodeURIComponent(pathname === '/' ? '/index.html' : pathname));
            assert(file.startsWith(webRoot + sep));
            response.setHeader('Content-Type', file.endsWith('.html') ? 'text/html' : 'application/octet-stream');
            response.end(await readFile(file));
        } catch {
            response.writeHead(404).end();
        }
    });
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    browser = await chromium.launch({ headless: true });
    const page = await browser.newPage();
    const errors = [];
    page.on('pageerror', (error) => errors.push(error.message));
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.getByText('sanitized report renders', { exact: true }).waitFor();
    await page.getByText('sanitized report renders', { exact: true }).click();
    const attachment = page.getByRole('link', { name: 'credentials', exact: true });
    await attachment.waitFor();
    const response = await page.request.get(new URL(await attachment.getAttribute('href'), page.url()).href);
    assert(response.ok());
    assert.deepEqual(await response.json(), { password: '[redacted]' });
    assert.deepEqual(errors, []);
    console.log('Real Playwright HTML report: viewer and attachments work after sanitization');
} finally {
    await browser?.close();
    server?.closeAllConnections();
    if (server?.listening) await new Promise((done) => server.close(done));
    assert(directory.startsWith(resolve(tmpdir()) + sep));
    await rm(directory, { recursive: true, force: true });
}
