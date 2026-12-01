import assert from 'node:assert/strict';
import { mkdir, mkdtemp, readFile, rm, stat, symlink, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { afterEach, beforeEach, describe, it } from 'node:test';

import { copyReactDocsUserLayer } from './layer.ts';

const core = {
    schemaVersion: '1.0' as const,
    navigation: [{ title: 'Button', path: 'components/button.md' }],
};
let workspace: string;
let output: string;

async function author(path: string, text: string) {
    const file = join(workspace, 'docs', path);
    await mkdir(dirname(file), { recursive: true });
    await writeFile(file, text);
}

function structure(navigation: unknown[]) {
    return author('structure.json', JSON.stringify({ schemaVersion: '1.0', navigation }));
}

const generate = () => copyReactDocsUserLayer(workspace, output, core);

beforeEach(async () => {
    workspace = await mkdtemp(join(tmpdir(), 'dsbuilder-react-docs-layer-'));
    output = join(workspace, 'bundle');
    await mkdir(output);
});
afterEach(() => rm(workspace, { recursive: true, force: true }));

describe('React documentation user layer', () => {
    it('is optional, including when docs contains only drafts', async () => {
        await author('draft.md', '# Draft');
        await generate();
        assert.deepEqual(JSON.parse(await readFile(join(output, 'structure-user.json'), 'utf8')), {
            schemaVersion: '1.0',
            navigation: [],
        });
    });

    it('copies only declared pages and their assets, preserving navigation and Markdown syntax', async () => {
        const navigation = [
            { title: 'Intro', path: 'guides/intro.md', subjects: ['guidelines.intro'] },
            { title: 'Other', path: 'guides/other.md', items: [], hidden: null, merge: null, subjects: null },
            { title: 'Private', hidden: true, items: [{ title: 'Unwritten', path: 'private.md' }] },
        ];
        await structure(navigation);
        const markdown = [
            '\uFEFF# Intro',
            '',
            '[![Preview](../images/demo.png "caption")](https://example.org)',
            '[Notes](./other.md?mode=full#read) and [Button](../components/button.md#api)',
            '[example][source] and ![demo][variant]',
            '',
            '[source]: ../examples/demo.ts "Source"',
            '[variant]: <../images/dark (mode).png> "Dark"',
            '',
            '`![example](missing.png)`',
            '',
            '    [template](missing.md)',
            '',
            '```md',
            '![example](missing.png)',
            '[source]: missing.ts',
            '```',
            '',
        ].join('\r\n');
        await author('guides/intro.md', markdown);
        await author('guides/other.md', 'See [intro](intro.md).');
        await author('images/demo.png', 'light');
        await author('images/dark (mode).png', 'dark');
        await author('examples/demo.ts', 'export {}');
        await author('draft.md', 'secret');
        await generate();

        assert.deepEqual(
            JSON.parse(await readFile(join(output, 'structure-user.json'), 'utf8')).navigation,
            navigation,
        );
        assert.equal(
            await readFile(join(output, 'content/user/guides/intro.md'), 'utf8'),
            markdown
                .replace('../images/demo.png', '../../../assets/user/images/demo.png')
                .replace('../components/button.md', '../../core/components/button.md')
                .replace('../examples/demo.ts', '../../../assets/user/examples/demo.ts')
                .replace('../images/dark (mode).png', '../../../assets/user/images/dark%20%28mode%29.png'),
        );
        assert.equal(await readFile(join(output, 'assets/user/images/dark%20%28mode%29.png'), 'utf8'), 'dark');
        assert.equal(await readFile(join(output, 'assets/user/images/demo.png'), 'utf8'), 'light');
        assert.equal(await readFile(join(output, 'assets/user/examples/demo.ts'), 'utf8'), 'export {}');
        assert.equal(await readFile(join(output, 'content/user/guides/other.md'), 'utf8'), 'See [intro](intro.md).');
        await assert.rejects(stat(join(output, 'content/user/draft.md')), { code: 'ENOENT' });
    });

    it('accepts a hide directive without a matching source file', async () => {
        await structure([{ title: 'Hidden button', path: 'components/button.md', hidden: true }]);
        await generate();
        await assert.rejects(stat(join(output, 'content/user/components/button.md')), { code: 'ENOENT' });
    });

    it('uses literal URI-safe archive entries for Unicode, escaped characters and Core merge identities', async () => {
        await structure([{ title: 'Usage', path: 'Usage guide.md', merge: 'prepend' }]);
        await author('Usage guide.md', '[Core](%D0%A6%D0%B2%D0%B5%D1%82.md) ![swatch](colors/a%23b.png)');
        await author('colors/a#b.png', 'swatch');
        const colorPage = encodeURIComponent('Цвет.md');
        await copyReactDocsUserLayer(workspace, output, {
            schemaVersion: '1.0',
            navigation: [
                { title: 'Цвет', path: colorPage },
                { title: 'Usage', path: 'Usage%20guide.md' },
            ],
        });
        const { navigation } = JSON.parse(await readFile(join(output, 'structure-user.json'), 'utf8'));
        assert.deepEqual(navigation, [{ title: 'Usage', path: 'Usage%20guide.md', merge: 'prepend' }]);
        assert.equal(
            await readFile(join(output, 'content/user/Usage%20guide.md'), 'utf8'),
            `[Core](../core/${colorPage}) ![swatch](../../assets/user/colors/a%23b.png)`,
        );
        assert.equal(await readFile(join(output, 'assets/user/colors/a%23b.png'), 'utf8'), 'swatch');
    });

    it('rejects links to a Core page excluded by an authored group directive', async () => {
        await structure([
            { title: 'Intro', path: 'intro.md' },
            { title: 'Components', hidden: true },
        ]);
        await author('intro.md', '[Button](components/button.md)');
        await assert.rejects(
            copyReactDocsUserLayer(workspace, output, {
                schemaVersion: '1.0',
                navigation: [{ title: 'Components', items: core.navigation }],
            }),
            /not a published page: components\/button\.md/,
        );
    });

    it('preserves Core targets when a hidden author group contains an override for a different group', async () => {
        await structure([
            { title: 'Intro', path: 'intro.md' },
            { title: 'Private', hidden: true, items: [{ title: 'Draft button', path: 'components/button.md' }] },
        ]);
        await author('intro.md', '[Button](components/button.md)');
        await generate();
        assert.equal(
            await readFile(join(output, 'content/user/intro.md'), 'utf8'),
            '[Button](../core/components/button.md)',
        );
    });

    it('rejects broken links, unpublished pages and references that escape docs', async () => {
        await structure([{ title: 'Intro', path: 'intro.md' }]);
        await author('draft.md', 'unpublished');
        for (const target of ['missing.png', 'draft.md', '../outside.png', '%2e%2e/outside.png', '/absolute.png']) {
            await author('intro.md', `[link](${target})`);
            await assert.rejects(generate(), /intro\.md/);
        }
    });

    it('rejects invalid or duplicate page paths before copying files', async () => {
        await structure([{ title: 'Unsafe', path: '../outside.md' }]);
        await assert.rejects(generate(), /outside\.md/);
        await structure([
            { title: 'A', path: 'one.md' },
            { title: 'B', path: 'one.md' },
        ]);
        await assert.rejects(generate(), /duplicate.*one\.md/i);
    });

    it('does not follow linked assets or structures outside docs', { skip: process.platform === 'win32' }, async () => {
        await structure([{ title: 'Intro', path: 'intro.md' }]);
        await author('intro.md', '![asset](image.png)');
        await writeFile(join(workspace, 'private.png'), 'private');
        await symlink(join(workspace, 'private.png'), join(workspace, 'docs/image.png'));
        await assert.rejects(generate(), /image\.png/);
        await rm(join(workspace, 'docs/structure.json'));
        await symlink(join(workspace, 'private.png'), join(workspace, 'docs/structure.json'));
        await assert.rejects(generate(), /structure\.json/);
    });
});
