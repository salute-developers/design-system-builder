import assert from 'node:assert/strict';
import { mkdtemp, readFile, readdir, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, it } from 'node:test';

import type { Meta } from './generator/componentBuilder/type.ts';

import { generateBaseFileStructure, generateComponentsFiles } from './generator/generate.ts';
import { assertExportsWrapperConfig, assertWrapperExports, createComponentIndex } from './generator/creators/createComponentIndex.ts';
import { createCompositeIndex } from './generator/creators/createCompositeComponent.ts';
import { DEFAULT_NPM_PACKAGE_SCOPE, resolveNpmPackageScope } from './generator/utils/index.ts';

/** Компонент без свойств и значений: генератор пишет только обёртку и берёт шаблоны из `templates/<X>`. */
const emptyComponent = (name: string) =>
    ({
        name,
        description: '',
        sources: { api: [], configs: [{ id: `${name}-default`, name: 'default', config: { variations: [] } }] },
    }) as unknown as Meta;

let pathToDir: string;

beforeEach(async () => {
    pathToDir = join(await mkdtemp(join(tmpdir(), 'dsbuilder-generator-')), 'package');
});

afterEach(async () => {
    await rm(join(pathToDir, '..'), { recursive: true, force: true });
});

/** Минимальная заготовка пакета `base` во временном каталоге теста. */
const base = () => ({ pathToDir, packageName: 'base', packageVersion: '0.1.0', coreVersion: 'latest', hasComponents: true });

describe('generator', () => {
    it('копирует заготовку пакета из constants рядом с модулем генератора', async () => {
        await generateBaseFileStructure({
            pathToDir,
            packageName: 'base',
            packageVersion: '0.1.0',
            coreVersion: 'latest',
            hasComponents: true,
        });

        const files = await readdir(pathToDir);
        for (const file of ['rollup.config.mjs', 'babel.config.js', 'tsconfig.json', '.gitignore', '.npmignore', '.npmrc', 'scripts', 'package.json', 'src']) {
            assert.ok(files.includes(file), `${file} is missing`);
        }
        // Служебные файлы хранятся в заготовке без точки и получают её только в пакете.
        for (const stored of ['gitignore', 'npmignore', 'npmrc']) {
            assert.ok(!files.includes(stored), `${stored} must be renamed`);
        }
        const packageJson = JSON.parse(await readFile(join(pathToDir, 'package.json'), 'utf8'));
        assert.equal(packageJson.name, `${resolveNpmPackageScope()}/base`);
    });

    it('без NPM_PACKAGE_SCOPE называет пакет в scope @sddsjs, с переменной — в её scope', async () => {
        const previous = process.env.NPM_PACKAGE_SCOPE;
        try {
            delete process.env.NPM_PACKAGE_SCOPE;
            await generateBaseFileStructure(base());
            assert.equal(JSON.parse(await readFile(join(pathToDir, 'package.json'), 'utf8')).name, '@sddsjs/base');

            process.env.NPM_PACKAGE_SCOPE = '@acme';
            await generateBaseFileStructure(base());
            assert.equal(JSON.parse(await readFile(join(pathToDir, 'package.json'), 'utf8')).name, '@acme/base');
        } finally {
            if (previous === undefined) delete process.env.NPM_PACKAGE_SCOPE;
            else process.env.NPM_PACKAGE_SCOPE = previous;
        }
    });

    it('неверный NPM_PACKAGE_SCOPE останавливает генерацию до очистки каталога', async () => {
        const previous = process.env.NPM_PACKAGE_SCOPE;
        await generateBaseFileStructure(base());
        try {
            process.env.NPM_PACKAGE_SCOPE = 'acme';
            await assert.rejects(
                generateBaseFileStructure(base()),
                /NPM_PACKAGE_SCOPE.*"acme"/,
            );
            assert.ok((await readdir(pathToDir)).includes('package.json'));
        } finally {
            if (previous === undefined) delete process.env.NPM_PACKAGE_SCOPE;
            else process.env.NPM_PACKAGE_SCOPE = previous;
        }
    });

    it('читает манифест и копирует шаблоны компонента из templates', async () => {
        await generateBaseFileStructure({
            pathToDir,
            packageName: 'base',
            packageVersion: '0.1.0',
            coreVersion: 'latest',
            hasComponents: true,
        });
        await generateComponentsFiles({ pathToDir, componentsMeta: [emptyComponent('Body')] });

        const components = join(pathToDir, 'src', 'components');
        // Пустой Skeleton: шаблонная обёртка импортирует конфиг темы, которого у пустого компонента нет.
        await assert.rejects(generateComponentsFiles({ pathToDir, componentsMeta: [emptyComponent('Skeleton')] }), /Skeleton.*default/);
        // Дополнительный файл шаблона `templates/Body/BodySizes.tsx` скопирован и реэкспортирован.
        assert.ok((await readdir(join(components, 'Body'))).includes('BodySizes.tsx'));
        assert.match(await readFile(join(components, 'Body', 'index.ts'), 'utf8'), /export \* from '\.\/BodySizes'/);
    });

    it('Skeleton: обёртка из шаблона экспортирует набор sdds-serv без Skeleton, конфиг темы — из данных', async () => {
        const skeleton = {
            name: 'Skeleton',
            description: '',
            sources: {
                api: [
                    {
                        id: 'lineHeight',
                        name: 'lineHeight',
                        type: 'dimension',
                        variations: null,
                        platformMappings: { xml: null, compose: null, ios: null, web: [{ name: 'lineHeight', adjustment: null }] },
                    },
                ],
                variations: [{ id: 'size', name: 'size' }],
                configs: [
                    {
                        id: 'default',
                        name: 'default',
                        config: {
                            defaultVariations: [{ variationID: 'size', styleID: 'size:bodyM' }],
                            invariantProps: [],
                            variations: [
                                {
                                    id: 'size',
                                    styles: [
                                        {
                                            name: 'bodyM',
                                            id: 'size:bodyM',
                                            intersections: null,
                                            props: [{ id: 'lineHeight', value: '20', states: [] }],
                                        },
                                    ],
                                },
                            ],
                        },
                    },
                ],
            },
        } as unknown as Meta;
        await generateBaseFileStructure(base());
        await generateComponentsFiles({ pathToDir, componentsMeta: [skeleton] });

        const dir = join(pathToDir, 'src', 'components', 'Skeleton');
        const wrapper = await readFile(join(dir, 'Skeleton.ts'), 'utf8');
        assert.match(wrapper, /export const LineSkeleton = component\(mergedLineSkeletonConfig\);/);
        assert.match(wrapper, /export const TextSkeleton = textSkeleton\(LineSkeleton\);/);
        assert.match(wrapper, /from '\.\/Skeleton\.config'/);
        assert.match(await readFile(join(dir, 'Skeleton.config.ts'), 'utf8'), /lineHeight/);
        const index = await readFile(join(dir, 'index.ts'), 'utf8');
        assert.equal(index.trim(), "export { LineSkeleton, TextSkeleton, RectSkeleton, withSkeleton } from './Skeleton';");
        assert.doesNotMatch(index, /export \{ Skeleton\b/);
    });

    it('exports манифеста заменяет имя компонента в реэкспорте обёртки и сочетается с reexports.local', () => {
        assert.equal(
            createComponentIndex('Toast', { exports: ['ToastA'], reexports: { local: ['ToastProvider'] } }).split('\n')[0],
            "export { ToastA, ToastProvider } from './Toast';",
        );
        assert.equal(createComponentIndex('Toast', { reexports: { local: ['ToastProvider'] } }).split('\n')[0], "export { Toast, ToastProvider } from './Toast';");
        const composite = createCompositeIndex('Steps', ['StepItem'], [], { exports: ['StepsA'] });
        assert.match(composite, /export \{ StepsA \} from '\.\/Steps';/);
        assert.match(composite, /export \{ StepItem \} from '\.\/StepItem';/);
        assert.throws(() => createCompositeIndex('Steps', ['StepItem'], [], {}, { StepItem: { exports: ['A'] } }), /StepItem.*exports/);
    });

    it('exports без шаблонной обёртки — ошибка генерации с именем компонента', () => {
        assert.throws(() => assertWrapperExports('Badge', { exports: ['BadgeA'] }, false), /Badge.*exports/);
        assert.doesNotThrow(() => assertWrapperExports('Skeleton', { exports: ['LineSkeleton'] }, true));
        assert.doesNotThrow(() => assertWrapperExports('Badge', {}, false));
        assert.throws(() => assertExportsWrapperConfig('Skeleton', { exports: ['A'] }, ['default', 'clear'], false), /default/);
        assert.throws(() => assertExportsWrapperConfig('Skeleton', { exports: ['A'] }, ['lines'], false), /default/);
        assert.doesNotThrow(() => assertExportsWrapperConfig('Skeleton', { exports: ['A'] }, ['default'], false));
    });

    it('Grid: вид по точкам перелома из значений стиля и число колонок типа integer', async () => {
        const api = (name: string, type: string) => ({
            id: name,
            name,
            type,
            variations: null,
            platformMappings: { xml: null, compose: null, ios: null, web: [{ name, adjustment: null }] },
        });
        const grid = {
            name: 'Grid',
            description: '',
            sources: {
                api: [api('smallMMinWidth', 'dimension'), api('largeMMinWidth', 'dimension'), api('smallMColsCount', 'integer')],
                variations: [{ id: 'view', name: 'view' }],
                configs: [
                    {
                        id: 'default',
                        name: 'default',
                        config: {
                            defaultVariations: [{ variationID: 'view', styleID: 'view:default' }],
                            invariantProps: [],
                            variations: [
                                {
                                    id: 'view',
                                    styles: [
                                        {
                                            name: 'default',
                                            id: 'view:default',
                                            intersections: null,
                                            props: [
                                                { id: 'smallMMinWidth', value: '1', states: [] },
                                                { id: 'largeMMinWidth', value: '1200', states: [] },
                                                { id: 'smallMColsCount', value: '6', states: [] },
                                            ],
                                        },
                                    ],
                                },
                            ],
                        },
                    },
                ],
            },
        } as unknown as Meta;
        await generateBaseFileStructure(base());
        await generateComponentsFiles({ pathToDir, componentsMeta: [grid] });

        const config = await readFile(join(pathToDir, 'src', 'components', 'Grid', 'Grid.config.ts'), 'utf8');
        assert.match(config, /import \{ css, getBaseGridView, gridTokens \}/);
        assert.match(
            config,
            /\$\{getBaseGridView\(\{ \[gridTokens\.largeMMinWidth\]: '75rem', \[gridTokens\.smallMMinWidth\]: '0\.0625rem' \}, 'default'\)\};/,
        );
        assert.match(config, /\$\{gridTokens\.smallMColsCount\}: 6;/);
    });

    it('шаблон по значению вариации: стиль и пересечение берут его, другие значения и инварианты — базовый', async () => {
        const web = {
            name: 'contentLabelInnerPadding',
            adjustment: '$1 0 0.375rem 0',
            variationAdjustments: { size: { xl: '$1 0 0.813rem 0' } },
        };
        const textField = {
            name: 'TextField',
            description: '',
            sources: {
                api: [
                    {
                        id: 'contentLabelInnerPadding',
                        name: 'contentLabelInnerPadding',
                        type: 'dimension',
                        variations: null,
                        platformMappings: { xml: null, compose: null, ios: null, web: [web] },
                    },
                ],
                variations: [
                    { id: 'size', name: 'size' },
                    { id: 'view', name: 'view' },
                ],
                configs: [
                    {
                        id: 'default',
                        name: 'default',
                        config: {
                            defaultVariations: [
                                { variationID: 'size', styleID: 'size:m' },
                                { variationID: 'view', styleID: 'view:default' },
                            ],
                            invariantProps: [{ id: 'contentLabelInnerPadding', value: '20', states: [] }],
                            variations: [
                                {
                                    id: 'size',
                                    styles: [
                                        {
                                            name: 'xl',
                                            id: 'size:xl',
                                            intersections: null,
                                            props: [{ id: 'contentLabelInnerPadding', value: '29.008', states: [] }],
                                        },
                                        {
                                            name: 'm',
                                            id: 'size:m',
                                            intersections: null,
                                            props: [{ id: 'contentLabelInnerPadding', value: '22', states: [] }],
                                        },
                                    ],
                                },
                                {
                                    id: 'view',
                                    styles: [
                                        { name: 'default', id: 'view:default', intersections: null, props: [] },
                                        { name: 'accent', id: 'view:accent', intersections: null, props: [] },
                                    ],
                                },
                            ],
                            combinations: [
                                {
                                    styleIDs: ['size:xl', 'view:accent'],
                                    props: [{ id: 'contentLabelInnerPadding', value: '30', states: [] }],
                                },
                            ],
                        },
                    },
                ],
            },
        } as unknown as Meta;
        await generateBaseFileStructure(base());
        await generateComponentsFiles({ pathToDir, componentsMeta: [textField] });

        const config = await readFile(join(pathToDir, 'src', 'components', 'TextField', 'TextField.config.ts'), 'utf8');
        const key = /\$\{textFieldTokens\.contentLabelInnerPadding\}: ([^;]+);/g;
        const values = [...config.matchAll(key)].map((match) => match[1]);
        assert.ok(values.includes('1.813rem 0 0.813rem 0'), config);
        assert.ok(values.includes('1.375rem 0 0.375rem 0'), config);
        assert.ok(values.includes('1.25rem 0 0.375rem 0'), config);
        assert.ok(values.includes('1.875rem 0 0.813rem 0'), config);
        assert.equal(values.length, 4, config);
    });

    it('шаблоны по конфигурации: clear берёт свои в стиле, сочетании и инварианте, default — общие', async () => {
        const web = {
            name: 'indicatorWithoutLabelInner',
            adjustment: 'auto 0 $1 auto',
            configurationAdjustments: {
                clear: { adjustment: '$1 -1.25rem auto auto', variationAdjustments: { size: { s: '$1 -1.125rem auto auto' } } },
            },
        };
        const props = (value: string) => [{ id: 'indicatorWithoutLabelInner', value, states: [] }];
        const config = (prefix: string) => ({
            defaultVariations: [
                { variationID: 'size', styleID: 'size:m' },
                { variationID: 'view', styleID: 'view:default' },
            ],
            invariantProps: props('8'),
            variations: [
                {
                    id: 'size',
                    styles: [
                        { name: 'm', id: 'size:m', intersections: null, props: props(`${prefix}41.008`) },
                        { name: 's', id: 'size:s', intersections: null, props: props(`${prefix}37.008`) },
                    ],
                },
                {
                    id: 'view',
                    styles: [
                        { name: 'default', id: 'view:default', intersections: null, props: [] },
                        { name: 'accent', id: 'view:accent', intersections: null, props: [] },
                    ],
                },
            ],
            combinations: [{ styleIDs: ['size:m', 'view:accent'], props: props(`${prefix}16`) }],
        });
        const range = {
            name: 'Range',
            description: '',
            sources: {
                api: [
                    {
                        id: 'indicatorWithoutLabelInner',
                        name: 'indicatorWithoutLabelInner',
                        type: 'dimension',
                        variations: null,
                        platformMappings: { xml: null, compose: null, ios: null, web: [web] },
                    },
                ],
                variations: [
                    { id: 'size', name: 'size' },
                    { id: 'view', name: 'view' },
                ],
                configs: [
                    { id: 'default', name: 'default', config: config('') },
                    { id: 'clear', name: 'clear', config: config('') },
                ],
            },
        } as unknown as Meta;
        await generateBaseFileStructure(base());
        await generateComponentsFiles({ pathToDir, componentsMeta: [range] });

        const dir = join(pathToDir, 'src', 'components', 'Range');
        const valuesOf = async (file: string) =>
            [...(await readFile(join(dir, file), 'utf8')).matchAll(/\$\{rangeTokens\.indicatorWithoutLabelInner\}: ([^;]+);/g)].map(
                (match) => match[1],
            );
        assert.deepEqual(
            (await valuesOf('Range.config.ts')).sort(),
            ['auto 0 0.5rem auto', 'auto 0 1rem auto', 'auto 0 2.313rem auto', 'auto 0 2.563rem auto'].sort(),
        );
        assert.deepEqual(
            (await valuesOf('Range.clear.config.ts')).sort(),
            ['0.5rem -1.25rem auto auto', '1rem -1.25rem auto auto', '2.313rem -1.125rem auto auto', '2.563rem -1.25rem auto auto'].sort(),
        );
    });

    it('компонент, которому нужна тема, пишет только в пакет с темой', async () => {
        await generateBaseFileStructure(base());
        await generateComponentsFiles({ pathToDir, componentsMeta: [emptyComponent('ViewContainer'), emptyComponent('Image')], hasTheme: false });

        const components = join(pathToDir, 'src', 'components');
        assert.deepEqual(await readdir(components), ['Image']);

        await generateComponentsFiles({ pathToDir, componentsMeta: [emptyComponent('ViewContainer')] });
        // Обёртку даёт шаблон: вид onDark/onLight — из `viewContainer` темы пакета.
        assert.match(await readFile(join(components, 'ViewContainer', 'ViewContainer.ts'), 'utf8'), /from '\.\.\/\.\.\/theme'/);
    });
});

describe('resolveNpmPackageScope', () => {
    it('без переменной или с пустой строкой возвращает @sddsjs', () => {
        assert.equal(DEFAULT_NPM_PACKAGE_SCOPE, '@sddsjs');
        assert.equal(resolveNpmPackageScope({}), '@sddsjs');
        assert.equal(resolveNpmPackageScope({ NPM_PACKAGE_SCOPE: '  ' }), '@sddsjs');
    });

    it('возвращает заданный scope', () => {
        assert.equal(resolveNpmPackageScope({ NPM_PACKAGE_SCOPE: '@acme' }), '@acme');
        assert.equal(resolveNpmPackageScope({ NPM_PACKAGE_SCOPE: '@my-org.design' }), '@my-org.design');
    });

    it('отклоняет значения не по правилам npm', () => {
        for (const value of ['acme', '@', '@Acme', '@.acme', '@ac me', '@acme/base']) {
            assert.throws(() => resolveNpmPackageScope({ NPM_PACKAGE_SCOPE: value }), /NPM_PACKAGE_SCOPE/, value);
        }
    });
});
