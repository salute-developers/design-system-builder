import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { before, describe, it } from 'node:test';

import { DEFAULT_SEEDS } from '../local/component-seeds.ts';
import { assertVariationsFitCore } from './component-source.ts';
import { buildApiMeta, type ApiMetaResult } from './generate-api-meta.ts';
import { cliDirectory } from './package-output.ts';
import { variationCoreProblem, type ApiMetaComponent } from './web-mapping/index.ts';

// INFO: Тесты читают установленный пакет ядра: правило проверяется на тех типах, против которых собирается пакет.
describe('coreProps: пропсы корня ядра в API-мете', () => {
    let result: ApiMetaResult;
    let byName: Map<string, ApiMetaComponent>;
    const prop = (component: string, name: string) =>
        byName.get(component)?.coreProps?.find((candidate) => candidate.name === name);

    before(async () => {
        result = await buildApiMeta({ packageName: '@salutejs/plasma-new-hope' }, cliDirectory);
        byName = new Map(result.metadata.map((component) => [component.componentName, component]));
    });

    it('Select с пустыми базовыми вариациями: view и size — строки, title — атрибут HTML', () => {
        assert.deepEqual(prop('Select', 'view'), { name: 'view', kind: 'string' });
        assert.deepEqual(prop('Select', 'size'), { name: 'size', kind: 'string' });
        assert.deepEqual(prop('Select', 'title'), { name: 'title', kind: 'other' });
    });

    it('объединение пропсов Slider: литералы всех веток без дублей', () => {
        assert.deepEqual(prop('Slider', 'orientation'), {
            name: 'orientation',
            kind: 'literals',
            values: ['horizontal', 'vertical'],
        });
        assert.deepEqual(prop('Slider', 'pointerSize')?.values, ['small', 'large', 'none']);
        assert.deepEqual(prop('Slider', 'labelPlacement')?.values, ['top', 'left', 'none', 'inner', 'outer']);
    });

    it('литералы в порядке объявления', () => {
        assert.deepEqual(prop('Progress', 'labelPlacement')?.values, ['top', 'left', 'none']);
    });

    it('булев проп', () => {
        assert.deepEqual(prop('TextField', 'readOnly'), { name: 'readOnly', kind: 'boolean' });
    });

    it('конфиги по appearance (Tabs) и конфиг-фабрика (Steps)', () => {
        assert.equal(prop('Tabs', 'orientation')?.kind, 'literals');
        assert.equal(prop('Steps', 'size')?.kind, 'string');
    });

    it('компонент без конфига ядра — без coreProps и с предупреждением', () => {
        assert.equal(byName.get('Portal')?.coreProps, undefined);
        assert.match(result.warnings.join('\n'), /Portal/);
    });

    it('канал labelPlacement у компонентов со встроенным TextField', () => {
        for (const component of ['Select', 'Combobox', 'Autocomplete', 'TextField']) {
            const key = byName.get(component)?.params.find((param) => param.type === 'enum');
            assert.deepEqual(
                key && { paramName: key.paramName, values: key.values, default: key.default },
                { paramName: 'labelPlacement', values: ['none', 'outer', 'inner'], default: 'outer' },
                component,
            );
        }
    });

    it('все вариации сидов ds-service допустимы', () => {
        const seeds = JSON.parse(readFileSync(DEFAULT_SEEDS, 'utf8')) as {
            components: Array<{ name: string; variations: Array<{ name: string; styles: Array<{ name: string }> }> }>;
        };
        const problems = seeds.components.flatMap((component) =>
            component.variations.flatMap((variation) => {
                const problem = variationCoreProblem(byName.get(component.name), {
                    name: variation.name,
                    styles: variation.styles.map((style) => style.name),
                });
                return problem ? [`${component.name}.${variation.name}: ${JSON.stringify(problem)}`] : [];
            }),
        );
        assert.deepEqual(problems, []);
    });
});

describe('assertVariationsFitCore: отказ генератора', () => {
    const progress: ApiMetaComponent = {
        componentName: 'Progress',
        params: [],
        coreProps: [
            { name: 'labelPlacement', kind: 'literals', values: ['top', 'left', 'none'] },
            { name: 'disabled', kind: 'boolean' },
            { name: 'size', kind: 'string' },
        ],
    };

    it('стиль вне перечисления пропа ядра: ошибка с компонентом, вариацией и стилем', () => {
        assert.throws(
            () =>
                assertVariationsFitCore(
                    'Progress',
                    [{ bindings: [{ name: 'labelPlacement', type: 'enum', values: ['top', 'compact'] }] }],
                    progress,
                ),
            /Component Progress: variation "labelPlacement" conflicts with core prop "labelPlacement": styles compact/,
        );
    });

    it('булева вариация с записями true и false под булевым пропом: ошибка, как у генерации конфига', () => {
        assert.throws(
            () =>
                assertVariationsFitCore(
                    'Progress',
                    [
                        {
                            bindings: [{ name: 'disabled', type: 'boolean' }],
                            variations: [
                                { id: 'disabled-on', binding: [{ name: 'disabled', value: true }], props: {} },
                                { id: 'disabled-off', binding: [{ name: 'disabled', value: false }], props: {} },
                            ],
                        },
                    ],
                    progress,
                ),
            /Component Progress: variation "disabled" conflicts with core prop "disabled": the core prop is boolean/,
        );
    });

    it('булева вариация только с записью true под булевым пропом — флаг, проходит', () => {
        assert.doesNotThrow(() =>
            assertVariationsFitCore(
                'Progress',
                [
                    {
                        bindings: [{ name: 'disabled', type: 'boolean', defaultValue: false }],
                        variations: [{ id: 'disabled', binding: [{ name: 'disabled', value: true }], props: {} }],
                    },
                ],
                progress,
            ),
        );
    });

    it('флаговая вариация булева пропа и вариация пропа-строки проходят', () => {
        assert.doesNotThrow(() =>
            assertVariationsFitCore(
                'Progress',
                [
                    {
                        bindings: [
                            { name: 'disabled', type: 'boolean' },
                            { name: 'size', type: 'enum', values: ['xl', 'm'] },
                        ],
                    },
                ],
                progress,
            ),
        );
    });
});
