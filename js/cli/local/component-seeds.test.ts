import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, it } from 'node:test';

import { writeComponentEntries } from './component-package.ts';
import { main, type SeedPackage } from './component-seeds.ts';

const existing: SeedPackage = {
    components: [
        {
            name: 'TextField',
            propertyVariations: [{ property: 'color', variation: 'view' }],
            variations: [{ name: 'view', description: 'Вид', styles: [{ name: 'default', description: 'default' }] }],
            appearances: [
                {
                    name: 'default',
                    defaults: { view: 'default' },
                    values: { view: { default: [{ prop: 'color', token: 'text.default.primary' }] } },
                    invariants: [],
                },
            ],
        },
        { name: 'Zebra', propertyVariations: [], variations: [], appearances: [{ name: 'default' }] },
    ],
    dependencies: [{ parent: 'Zebra', child: 'TextField', type: 'reuse', order: 1 }],
};

describe('seeds:update', () => {
    let dir = '';
    let seeds = '';
    let pkg = '';
    let tokens = '';
    const run = (...flags: string[]) =>
        main(['--from', pkg, '--seeds', seeds, '--token-definitions', tokens, ...flags]);
    const read = () => JSON.parse(readFileSync(seeds, 'utf8')) as SeedPackage;

    beforeEach(() => {
        dir = mkdtempSync(join(tmpdir(), 'dsb-seeds-'));
        seeds = join(dir, 'component-seeds.json');
        pkg = join(dir, 'components');
        tokens = join(dir, 'token-definitions.json');
        writeFileSync(seeds, JSON.stringify(existing));
        writeFileSync(
            tokens,
            JSON.stringify([{ name: 'text.default.primary' }, { name: 'text.default.secondary' }, { name: 'round.m' }]),
        );
        writeComponentEntries(
            pkg,
            'Attach',
            [
                {
                    styleName: 'default',
                    config: {
                        props: { disabledOpacity: { type: 'float', value: 0.4 } },
                        bindings: [
                            { name: 'size', type: 'enum', values: ['m', 's'], defaultValue: 'm' },
                            { name: 'stretch', type: 'boolean' },
                        ],
                        variations: [
                            {
                                id: 'm',
                                binding: [{ name: 'size', value: 'm' }],
                                props: {
                                    radius: { type: 'shape', value: 'round.m' },
                                    textStyle: { type: 'typography', value: 'body.m.normal' },
                                    color: {
                                        type: 'color',
                                        default: 'text.default.primary',
                                        states: [{ state: ['hovered'], value: 'text.default.secondary' }],
                                    } as never,
                                    background: { type: 'color', default: '#F3A912' },
                                    padding: { type: 'dimension', value: 8 },
                                },
                            },
                            { id: 's', binding: [{ name: 'size', value: 's' }], props: undefined as never },
                        ],
                    },
                },
            ],
            false,
        );
        writeComponentEntries(
            pkg,
            'TextField',
            [
                {
                    styleName: 'clear',
                    config: {
                        props: {},
                        bindings: [
                            { name: 'view', type: 'enum', values: ['default', 'negative'], defaultValue: 'default' },
                        ],
                        variations: [
                            {
                                id: 'negative',
                                binding: [{ name: 'view', value: 'negative' }],
                                props: { color: { type: 'color', default: 'text.default.secondary' } },
                            },
                        ],
                    },
                },
            ],
            false,
        );
        writeComponentEntries(
            pkg,
            'ViewContainer',
            [{ styleName: 'default', config: { props: {}, bindings: [], variations: [] } }],
            false,
        );
    });
    afterEach(() => rmSync(dir, { recursive: true, force: true }));

    it('добавляет новый компонент: token по определениям, value для остального, состояния, флаг', async () => {
        await run('--component=Attach', '--dependency=Attach:TextField:reuse');
        const attach = read().components.find((item) => item.name === 'Attach')!;

        assert.deepEqual(attach.variations, [
            {
                name: 'size',
                description: 'size',
                styles: [
                    { name: 'm', description: 'm' },
                    { name: 's', description: 's' },
                ],
            },
            { name: 'stretch', description: 'stretch', styles: [{ name: 'true', description: 'true' }] },
        ]);
        const [appearance] = attach.appearances;
        assert.deepEqual(appearance.defaults, { size: 'm' });
        assert.deepEqual(appearance.invariants, [{ prop: 'disabledOpacity', value: '0.4' }]);
        assert.deepEqual(appearance.values, {
            size: {
                m: [
                    { prop: 'radius', token: 'round.m' },
                    { prop: 'textStyle', value: 'body.m.normal' },
                    { prop: 'color', token: 'text.default.primary' },
                    { prop: 'color', token: 'text.default.secondary', state: 'hovered' },
                    { prop: 'background', value: '#F3A912' },
                    { prop: 'padding', value: '8' },
                ],
            },
        });
        assert.equal(JSON.stringify(attach).includes('adjust'), false);
        assert.deepEqual(read().dependencies, [
            { parent: 'Attach', child: 'TextField', type: 'reuse', order: 1 },
            { parent: 'Zebra', child: 'TextField', type: 'reuse', order: 1 },
        ]);
        assert.deepEqual(
            read().components.map((item) => item.name),
            ['Attach', 'TextField', 'Zebra'],
        );
    });

    it('добавляет appearance, не трогая прежний, и дополняет стили и привязки', async () => {
        await run('--component=TextField:clear');
        const textField = read().components.find((item) => item.name === 'TextField')!;

        assert.deepEqual(textField.appearances[0], existing.components[0].appearances[0]);
        assert.equal(textField.appearances[1].name, 'clear');
        assert.deepEqual(textField.variations, [
            {
                name: 'view',
                description: 'Вид',
                styles: [
                    { name: 'default', description: 'default' },
                    { name: 'negative', description: 'negative' },
                ],
            },
        ]);
        assert.deepEqual(textField.propertyVariations, [{ property: 'color', variation: 'view' }]);
    });

    it('пустой компонент получает appearance default без значений; неназванные записи и повторный запуск не меняются', async () => {
        await run('--component=ViewContainer');
        const once = readFileSync(seeds, 'utf8');
        const viewContainer = read().components.find((item) => item.name === 'ViewContainer')!;

        assert.deepEqual(viewContainer.appearances, [{ name: 'default', defaults: {}, values: {}, invariants: [] }]);
        assert.deepEqual(
            read().components.find((item) => item.name === 'Zebra'),
            existing.components[1],
        );
        assert.equal(once.endsWith('\n'), false);

        await run('--component=ViewContainer');
        assert.equal(readFileSync(seeds, 'utf8'), once);
    });

    it('обновлённый appearance остаётся на прежнем месте, прежние appearance сохраняют свои вариации', async () => {
        const tabs = {
            name: 'Tabs',
            propertyVariations: [{ property: 'color', variation: 'view' }],
            variations: [{ name: 'view', description: 'Вид', styles: [{ name: 'default', description: 'default' }] }],
            appearances: [
                { name: 'horizontal', defaults: { view: 'default' }, values: {}, invariants: [] },
                { name: 'vertical', variations: ['view'], defaults: { view: 'default' }, values: {}, invariants: [] },
            ],
        };
        writeFileSync(seeds, JSON.stringify({ components: [tabs], dependencies: [] }));
        writeComponentEntries(
            pkg,
            'Tabs',
            [
                {
                    styleName: 'horizontal',
                    config: {
                        props: {},
                        bindings: [
                            { name: 'view', type: 'enum', values: ['default'], defaultValue: 'default' },
                            { name: 'stretch', type: 'boolean' },
                        ],
                        variations: [],
                    },
                },
                {
                    styleName: 'diagonal',
                    config: {
                        props: {},
                        bindings: [{ name: 'view', type: 'enum', values: ['default'], defaultValue: 'default' }],
                        variations: [],
                    },
                },
            ],
            false,
        );

        await run('--component=Tabs:horizontal');
        const updated = read().components.find((item) => item.name === 'Tabs')!;
        // Замена на месте: первый appearance — по-прежнему horizontal, он остаётся конфигурацией по умолчанию.
        assert.deepEqual(
            updated.appearances.map((item) => item.name),
            ['horizontal', 'vertical'],
        );
        assert.deepEqual(
            updated.variations.map((item) => item.name),
            ['view', 'stretch'],
        );
        assert.equal(updated.appearances[0].variations, undefined);

        await run('--component=Tabs:diagonal');
        const extended = read().components.find((item) => item.name === 'Tabs')!;
        assert.deepEqual(
            extended.appearances.map((item) => [item.name, item.variations]),
            [
                ['horizontal', undefined],
                ['vertical', ['view']],
                ['diagonal', ['view']],
            ],
        );
    });

    it('новая вариация не подключается к прежнему appearance без своего списка вариаций', async () => {
        writeComponentEntries(
            pkg,
            'TextField',
            [
                {
                    styleName: 'vertical',
                    config: {
                        props: {},
                        bindings: [
                            { name: 'view', type: 'enum', values: ['default'], defaultValue: 'default' },
                            { name: 'stretch', type: 'boolean' },
                        ],
                        variations: [],
                    },
                },
            ],
            false,
        );

        await run('--component=TextField:vertical');
        const textField = read().components.find((item) => item.name === 'TextField')!;

        assert.deepEqual(
            textField.variations.map((item) => item.name),
            ['view', 'stretch'],
        );
        // У default списка не было: он использовал все вариации компонента до слияния, то есть только view.
        assert.deepEqual(textField.appearances[0].name, 'default');
        assert.deepEqual(textField.appearances[0].variations, ['view']);
        assert.equal(textField.appearances[1].variations, undefined);
    });

    it('останавливается, если в пакете нет названного appearance', async () => {
        await assert.rejects(run('--component=TextField:transparent'), /appearance «transparent».*TextField/);
    });
    describe('дополнения сидов и рантайм-пропсы', () => {
        let overrides = '';
        const overlay = {
            components: [
                {
                    name: 'TextField',
                    appearances: ['default', 'clear'],
                    combinations: [
                        {
                            styles: { size: 'xs', labelPlacement: 'inner' },
                            props: { labelPlacement: { type: 'enum', value: 'none' } },
                        },
                    ],
                },
            ],
        };
        const textFieldConfig = (labelValue: string) => ({
            props: {},
            bindings: [
                { name: 'size', type: 'enum' as const, values: ['m', 'xs'], defaultValue: 'm' },
                { name: 'labelPlacement', type: 'enum' as const, values: ['outer', 'inner'], defaultValue: 'outer' },
            ],
            variations: [
                {
                    id: 'outer',
                    binding: [{ name: 'labelPlacement', value: 'outer' }],
                    // Значение `enum`, совпавшее с именем токена, остаётся литералом.
                    props: { labelPlacement: { type: 'enum', value: labelValue } },
                },
            ],
        });
        const combination = { prop: 'labelPlacement', value: 'none', styles: { size: 'xs', labelPlacement: 'inner' } };

        beforeEach(() => {
            overrides = join(dir, 'seed-overrides.json');
            writeFileSync(overrides, JSON.stringify(overlay));
            writeComponentEntries(
                pkg,
                'TextField',
                [
                    { styleName: 'default', config: textFieldConfig('round.m') },
                    { styleName: 'clear', config: textFieldConfig('inner') },
                ],
                false,
            );
        });

        it('накладывает пересечение на оба appearance, enum — литералом, повторный запуск не меняет файл', async () => {
            await run('--component=TextField', '--overrides', overrides);
            const once = readFileSync(seeds, 'utf8');
            const textField = read().components.find((item) => item.name === 'TextField')!;

            assert.deepEqual(textField.appearances.map((item) => item.combinations), [[combination], [combination]]);
            assert.deepEqual(textField.appearances[0].values, {
                labelPlacement: { outer: [{ prop: 'labelPlacement', value: 'round.m' }] },
            });

            await run('--component=TextField', '--overrides', overrides);
            assert.equal(readFileSync(seeds, 'utf8'), once);
        });

        it('дополнение получает и сохранённый appearance компонента', async () => {
            await run('--component=TextField:default', '--overrides', overrides);
            writeComponentEntries(pkg, 'TextField', [{ styleName: 'clear', config: textFieldConfig('outer') }], false);
            await run('--component=TextField:clear', '--overrides', overrides);
            const textField = read().components.find((item) => item.name === 'TextField')!;

            assert.deepEqual(
                textField.appearances.map((item) => [item.name, item.combinations]),
                [
                    ['default', [combination]],
                    ['clear', [combination]],
                ],
            );
        });

        it('пропускает дополнение без нужного стиля', async () => {
            writeComponentEntries(
                pkg,
                'TextField',
                [{ styleName: 'default', config: { ...textFieldConfig('outer'), bindings: textFieldConfig('outer').bindings.slice(1) } }],
                false,
            );
            await run('--component=TextField', '--overrides', overrides);

            assert.equal(read().components.find((item) => item.name === 'TextField')!.appearances[0].combinations, undefined);
        });

        it('--overrides-only накладывает дополнения на текущие сиды без пакета', async () => {
            await run('--component=TextField', '--overrides', join(dir, 'missing.json'));
            const before = read();
            assert.equal(before.components.find((item) => item.name === 'TextField')!.appearances[0].combinations, undefined);

            await main(['--overrides-only', '--seeds', seeds, '--token-definitions', tokens, '--overrides', overrides]);
            const after = read();
            assert.deepEqual(
                after.components.find((item) => item.name === 'TextField')!.appearances.map((item) => item.combinations),
                [[combination], [combination]],
            );
            assert.deepEqual(
                after.components.filter((item) => item.name !== 'TextField'),
                before.components.filter((item) => item.name !== 'TextField'),
            );
        });
    });
});
