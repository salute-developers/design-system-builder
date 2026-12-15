import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdir, mkdtemp, readFile, readdir, rm, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join, relative } from 'node:path';
import { test, type TestContext } from 'node:test';
import { fileURLToPath } from 'node:url';
import { main } from './index.ts';

const host = 'https://plasma.example/versions/latest/';
const article = (title: string, route: string, body = '') =>
    `<html><head><link rel="canonical" href="${host}${route}"></head><body><article><div class="theme-doc-markdown"><h1>${title}</h1>${body}</div></article></body></html>`;

async function put(file: string, content: string) {
    await mkdir(dirname(file), { recursive: true });
    await writeFile(file, content);
}

async function fixture(t: TestContext) {
    const repo = await mkdtemp(join(tmpdir(), 'react-docs-test-'));
    t.after(() => rm(repo, { recursive: true, force: true }));
    const workspace = join(repo, 'design-systems/vertical');
    const sdds = join(workspace, '.sdds');
    const site = join(repo, 'website/vertical-docs');
    const build = join(site, 'build');
    const output = join(sdds, 'temp/docs');
    const pkg = join(repo, 'packages/vertical/package.json');
    await mkdir(sdds, { recursive: true });
    await put(pkg, JSON.stringify({ name: '@scope/design-system', version: '2.3.4-dev.0' }));
    return { workspace, sdds, site, build, output, pkg, run: () => main(['--sdds', sdds]) };
}

test('converts both route layouts, resolves deployment URLs and bundles only referenced files', async (t) => {
    const { build, output, run } = await fixture(t);
    await put(join(build, 'index.html'), article('Start', '', '<a href="components/Button/?a=b#api">Button</a>'));
    await put(join(build, 'ai/assistant-switch/index.html'), article('AssistantSwitch', 'ai/assistant-switch/'));
    await put(
        join(build, 'components/button/index.html'),
        article(
            'Button',
            'components/button/',
            `
        <a href="${host}intro">Go</a><a href="../../intro.html#x">Flat</a><a href="#api">Here</a>
        <img src="/versions/latest/images/button%20demo.svg?size=2#icon" alt="Demo">
        <a href="https://example.org/page">External</a><a href="/other-site/foo">Other</a>`,
        ),
    );
    await put(join(build, 'intro.html'), article('Intro', 'intro'));
    await put(join(build, '404.html'), '<main>Not found</main>');
    await put(join(build, 'images/button demo.svg'), 'sample svg');
    await put(join(build, 'assets/unused.js'), 'site chrome');
    await run();

    const core = JSON.parse(await readFile(join(output, 'structure-core.json'), 'utf8'));
    assert.deepEqual(
        core.navigation.flatMap((n: { path?: string }) => n.path ?? []),
        ['index.md', 'intro.md'],
    );
    const components = core.navigation.find((n: { title: string }) => n.title === 'components');
    const ai = core.navigation.find((n: { title: string }) => n.title === 'ai');
    assert.deepEqual(ai.items[0].subjects, ['components.assistant-switch']);
    assert.equal(components.items[0].title, 'Button');
    assert.equal(components.items[0].path, 'components/button.md');
    assert.deepEqual(components.items[0].subjects, ['components.button']);
    assert.deepEqual(JSON.parse(await readFile(join(output, 'structure-user.json'), 'utf8')), {
        schemaVersion: '1.0',
        navigation: [],
    });
    assert.deepEqual(JSON.parse(await readFile(join(output, 'meta/platform-context.json'), 'utf8')), {
        platform: 'react',
        artifact: { id: '@scope/design-system', version: '2.3.4-dev.0' },
    });
    const markdown = await readFile(join(output, 'content/core/components/button.md'), 'utf8');
    assert.match(markdown, /\[Go\]\(\.\.\/intro\.md\)/);
    assert.match(markdown, /\[Flat\]\(\.\.\/intro\.md#x\)/);
    assert.match(markdown, /\[Here\]\(#api\)/);
    assert.match(markdown, /\[External\]\(https:\/\/example\.org\/page\)/);
    assert.match(markdown, /\[Other\]\(https:\/\/plasma\.example\/other-site\/foo\)/);
    assert.match(markdown, /!\[Demo\]\(\.\.\/\.\.\/\.\.\/assets\/core\/images\/button%20demo\.svg\?size=2#icon\)/);
    assert.equal(await readFile(join(output, 'assets/core/images/button%20demo.svg'), 'utf8'), 'sample svg');
    assert.deepEqual(await readdir(join(output, 'assets/core')), ['images']);
    assert.match(await readFile(join(output, 'content/core/index.md'), 'utf8'), /components\/button\.md\?a=b#api/);
});

test('retains previous output on invalid input and removes stale pages after success', async (t) => {
    const { build, output, run } = await fixture(t);
    await put(join(build, 'old.html'), article('Old', 'old'));
    await run();
    await rm(join(build, 'old.html'));
    await put(join(build, 'new.html'), article('New', 'new', '<img src="missing.png" alt="where">'));
    await assert.rejects(run, /missing\.png/);
    assert.match(await readFile(join(output, 'content/core/old.md'), 'utf8'), /Old/);
    await put(join(build, 'missing.png'), 'asset');
    await run();
    assert.deepEqual(await readdir(join(output, 'content/core')), ['new.md']);
});

test('supports standalone site and package paths relative to the workspace', async (t) => {
    const { sdds, site, pkg, workspace, output, build } = await fixture(t);
    await put(join(build, 'hello.html'), '<article><div class="theme-doc-markdown"><h1>Hello</h1></div></article>');
    await main(['--sdds', sdds, '--site', relative(workspace, site), '--package-json', relative(workspace, pkg)]);
    assert.match(await readFile(join(output, 'content/core/hello.md'), 'utf8'), /Hello/);
});

test('installed command accepts workspace-relative environment paths and explicit overrides', async (t) => {
    const { workspace, site, pkg, build } = await fixture(t);
    const standalone = join(workspace, 'consumer');
    await mkdir(standalone);
    await put(join(build, 'guide.html'), article('Guide', 'guide'));
    const command = fileURLToPath(new URL('../../bin/dsbuilder-web-generator.js', import.meta.url));
    const paths = {
        DSBUILDER_REACT_DOCS_SITE: relative(standalone, site),
        DSBUILDER_REACT_DOCS_PACKAGE: relative(standalone, pkg),
    };
    execFileSync(process.execPath, [command, 'docs'], { cwd: standalone, env: { ...process.env, ...paths } });
    execFileSync(process.execPath, [command, 'docs', '--site', site, '--package-json', pkg], {
        cwd: standalone,
        env: { ...process.env, DSBUILDER_REACT_DOCS_SITE: 'missing', DSBUILDER_REACT_DOCS_PACKAGE: 'missing' },
    });
    assert.match(await readFile(join(standalone, '.sdds/temp/docs/content/core/guide.md'), 'utf8'), /Guide/);
});

test('rejects colliding output, symlinked asset targets and empty builds', async (t) => {
    const { build, output, sdds, run, pkg } = await fixture(t);
    await put(join(build, 'index.html'), '<main>Landing</main>');
    const outside = join(dirname(build), 'unpublished');
    await put(join(outside, 'other.html'), article('Unpublished', 'other/'));
    await symlink(outside, join(build, 'private-docs'), 'dir');
    await assert.rejects(run, /no.*doc/i);
    await put(join(build, 'index.html'), article('Start', '', '<img src="logo.svg" alt="Logo">'));
    await symlink(pkg, join(build, 'logo.svg'));
    await assert.rejects(run, /logo\.svg/);
    await mkdir(output, { recursive: true });
    await put(join(output, 'source/build/index.html'), article('Start', ''));
    await assert.rejects(main(['--sdds', sdds, '--site', join(output, 'source'), '--package-json', pkg]), /overlap/i);
    await rm(output, { recursive: true });
    await symlink(build, output);
    await assert.rejects(run, /symlink|symbolic/i);
    assert.match(await readFile(join(build, 'index.html'), 'utf8'), /Start/);
});

test('uses another page’s canonical base for a root document without metadata', async (t) => {
    const { build, output, run } = await fixture(t);
    const pages = '<a href="guide/">Guide</a><a href="search/">Search</a>';
    await put(join(build, 'index.html'), `<article><div class="markdown"><h1>Start</h1>${pages}</div></article>`);
    await put(join(build, 'guide/index.html'), article('Guide', 'guide/'));
    await put(join(build, 'search/index.html'), '<main>Interactive search</main>');
    await run();
    const markdown = await readFile(join(output, 'content/core/index.md'), 'utf8');
    assert.match(markdown, /\[Guide\]\(guide\.md\)/);
    assert.match(markdown, /\[Search\]\(https:\/\/plasma\.example\/versions\/latest\/search\/\)/);
});

test('materializes embedded Docusaurus assets as local files for the bundle validator', async (t) => {
    const { build, output, run } = await fixture(t);
    await put(join(build, 'index.html'), article('Logo', '', '<img src="data:image/png;base64,aGVsbG8=" alt="Logo">'));
    await run();
    const [image] = await readdir(join(output, 'assets/embedded'));
    assert.equal(await readFile(join(output, 'assets/embedded', image), 'utf8'), 'hello');
    assert.ok(
        (await readFile(join(output, 'content/core/index.md'), 'utf8')).includes(
            '![Logo](../../assets/embedded/' + image + ')',
        ),
    );
});
