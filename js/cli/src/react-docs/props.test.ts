import assert from 'node:assert/strict';
import { mkdir, mkdtemp, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { readReactProps } from './props.js';

test('matches additional component categories and verifies the version of Plasma passports', async (t) => {
    const site = await mkdtemp(join(tmpdir(), 'react-passports-'));
    t.after(() => rm(site, { recursive: true, force: true }));
    assert.equal((await readReactProps(site, '1.0'))('Button', 'components/button.md'), '');
    const data = join(site, 'mcpData');
    await mkdir(join(data, 'components'), { recursive: true });
    await mkdir(join(data, 'beta'));
    const put = (file: string, value: unknown) => writeFile(join(data, file), JSON.stringify(value));
    await put('manifest.json', { version: '1.0', paths: { components: 'components/index.json' } });
    await put('components/index.json', [{ href: '../beta/Button.json' }]);
    await put('beta/Button.json', {
        name: 'beta/Button',
        category: 'beta',
        api: {
            props: [
                {
                    name: 'size',
                    type: 'string | number',
                    required: true,
                    default: String.raw`a\|b`,
                    description: 'Размер',
                },
            ],
        },
    });
    const lookup = await readReactProps(site, '1.0');
    assert.match(lookup('Button', 'beta/button.md'), /` size ` \| ` string \\\| number ` \| Да/);
    assert.ok(lookup('Button', 'beta/button.md').includes('<code>a&#92;&#124;b</code>'));
    assert.equal(lookup('Button', 'components/button.md'), '');
    await assert.rejects(readReactProps(site, '2.0'), /does not match/);
    await put('components/index.json', [{ href: '../../private.json' }]);
    await writeFile(join(site, 'private.json'), '{}');
    await assert.rejects(readReactProps(site, '1.0'), /outside/);
});
