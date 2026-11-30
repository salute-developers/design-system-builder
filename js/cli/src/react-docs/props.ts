import { lstatSync } from 'node:fs';
import { realpath } from 'node:fs/promises';
import { dirname, join, resolve, sep } from 'node:path';

import { componentIndex, mcpManifest, passport, readJson, type ComponentProp } from './schema.ts';
import { escapeTablePipes, literalTableCode } from './table.ts';

type PropsLookup = (title: string, pagePath: string) => string;

// Docusaurus renders Plasma's PropsTable after hydration. Plasma exports the same props
// alongside its documentation in mcpData, including the vertical's types and defaults.
export async function readReactProps(siteDir: string, packageVersion: string): Promise<PropsLookup> {
    const root = await realpath(siteDir);
    async function fileIn(directory: string, path: string): Promise<string> {
        const file = await realpath(path);
        if (!file.startsWith(directory + sep)) {
            throw new Error(`React documentation file outside ${directory}: ${path}`);
        }
        return file;
    }
    const directory = join(root, 'mcpData');
    if (!lstatSync(directory, { throwIfNoEntry: false })) {
        return () => '';
    }
    const data = await fileIn(root, directory);
    const manifest = await readJson(await fileIn(data, join(data, 'manifest.json')), mcpManifest);
    if (manifest.version !== packageVersion) {
        throw new Error(`mcpData version ${manifest.version} does not match package version ${packageVersion}`);
    }
    if (!manifest.paths.components) {
        return () => '';
    }
    const index = await fileIn(data, resolve(data, manifest.paths.components));
    const tables = new Map<string, string>();
    for (const entry of await readJson(index, componentIndex)) {
        const file = await fileIn(data, resolve(dirname(index), entry.href));
        const { name, category, api } = await readJson(file, passport);
        if (api.props.length === 0) {
            continue;
        }
        const shortName = name.split('/').at(-1)!;
        const table = propsTable(shortName, api.props);
        tables.set(`${category}/${shortName.toLowerCase()}`, table);
    }
    return (title, pagePath) => {
        const [category, slug] = pagePath.replace(/\.md$/, '').split('/');
        return tables.get(`${category}/${title.toLowerCase()}`) ?? tables.get(`${category}/${slug}`) ?? '';
    };
}

function propsTable(name: string, props: ComponentProp[]): string {
    // Types frequently contain unions, JSX, generics and backticks. Code spans
    // keep those literal when the server parses the GFM table to build search chunks.
    const cell = (value: string) => escapeTablePipes(value.replace(/\s+/g, ' ').trim());
    const code = (value: string) => {
        if (value.includes('\\|')) {
            return literalTableCode(value);
        }
        const runs = Array.from(value.matchAll(/`+/g), ([ticks]) => ticks.length);
        const fence = '`'.repeat(1 + Math.max(0, ...runs));
        return value ? fence + ' ' + value + ' ' + fence : '';
    };
    const table = [
        `### Свойства ${name}`,
        '',
        '| Свойство | Тип | Обязательное | По умолчанию | Описание |',
        '| --- | --- | --- | --- | --- |',
    ];
    for (const prop of props) {
        const cells = [
            code(prop.name),
            code(prop.type),
            prop.required ? 'Да' : 'Нет',
            code(prop.default),
            prop.description.replaceAll('&', '&amp;').replaceAll('<', '&lt;'),
        ];
        table.push(`| ${cells.map(cell).join(' | ')} |`);
    }
    return '\n\n' + table.join('\n') + '\n';
}
