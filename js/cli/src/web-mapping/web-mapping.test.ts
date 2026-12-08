import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, it } from 'node:test';

import {
    type ApiMetaComponent,
    type CoreProp,
    type VariationCheckInput,
    type VariationProblem,
    variationCoreProblem,
    adjustedRadius,
    applyTemplate,
    basePropertyParams,
    buildRuntimeRules,
    colorSchemeVariationName,
    combinationMembersKey,
    colorVariableName,
    composeOf,
    coreConfigExportName,
    coreTokensExportName,
    pxToRem,
    runtimeKeysOf,
    STATE_PARAM_SUFFIX,
    toComponentName,
    typographyPartFor,
    typographyVariableBase,
    variationTreeOrder,
    webAdapter,
    type RuntimeRuleData,
    type RuntimeSource,
} from './index.ts';

/** Пример общей фикстуры порядка перекрытия: её же читает тест `resolveSelectedProps` клиента. */
interface OverrideOrderExample {
    name: string;
    variations: Array<{ name: string; colorScheme: boolean }>;
    invariant: Record<string, string>;
    styles: Record<string, Record<string, string>>;
    combinations: Array<{ members: Record<string, string>; values: Record<string, string> }>;
    cases: Array<{ selected: Record<string, string>; expected: Record<string, string> }>;
}

const overrideOrder = JSON.parse(
    readFileSync(join(import.meta.dirname, '__fixtures__', 'override-order.json'), 'utf8'),
) as OverrideOrderExample[];

/** Применение правил по порядку, как `resolveRuntimeProps` ядра, без запасных значений: сработавшее позже перекрывает. */
const applyRules = (rules: RuntimeRuleData[], selected: Record<string, string>) => {
    const result: Record<string, string> = {};
    for (const rule of rules) {
        if (Object.entries(rule.when).every(([variation, style]) => selected[variation] === String(style))) {
            Object.assign(result, rule.props);
        }
    }
    return result;
};

/** Источники примера в порядке хранения: правила не должны от него зависеть. */
const sourcesOf = (example: OverrideOrderExample): RuntimeSource[] => [
    { kind: 'invariant', when: {}, values: example.invariant },
    ...example.combinations.map(({ members, values }) => ({ kind: 'combination' as const, when: members, values })),
    ...Object.entries(example.styles).map(([key, values]) => {
        const [variation, style] = key.split('=');
        return { kind: 'variation' as const, when: { [variation]: style }, values };
    }),
];

/** Все значения примера допустимы: список ключа — все встреченные значения. */
const keysOf = (sources: RuntimeSource[]) => {
    const keys: Record<string, { values: string[]; default: string }> = {};
    for (const { values } of sources) {
        for (const [property, value] of Object.entries(values)) {
            keys[property] ??= { values: [], default: value };
            if (!keys[property].values.includes(value)) keys[property].values.push(value);
        }
    }
    return keys;
};

describe('web-mapping', () => {
    it('applyTemplate подставляет значения и оставляет номер без значения', () => {
        assert.equal(applyTemplate('0 $1 -0.125rem', ['1rem']), '0 1rem -0.125rem');
        assert.equal(applyTemplate('$1 $2', ['a']), 'a $2');
        assert.equal(applyTemplate('$0 $01', ['a']), '$0 a');
    });

    it('basePropertyParams берёт параметры свойства без состояния', () => {
        const component = {
            componentName: 'Button',
            params: [
                { paramName: 'buttonColor', type: 'color', id: 'color' },
                { paramName: 'buttonColorHover', type: 'color', id: 'color', state: 'hovered' },
                { paramName: 'buttonHeight', type: 'dimension', id: 'height' },
            ],
        };
        assert.deepEqual(basePropertyParams(component, 'color').map((param) => param.paramName), ['buttonColor']);
        assert.deepEqual(basePropertyParams(undefined, 'color'), []);
        assert.equal(STATE_PARAM_SUFFIX.hovered, 'Hover');
        assert.equal(STATE_PARAM_SUFFIX.pressed, 'Active');
    });

    it('composeOf возвращает дочерние компоненты в порядке адаптера', () => {
        const tabs = webAdapter.find((entry) => entry.componentName === 'tabs');
        assert.deepEqual(composeOf(tabs, webAdapter), [
            { id: 'icon-tab-item', name: 'IconTabItem' },
            { id: 'tab-item', name: 'TabItem' },
        ]);
        assert.deepEqual(composeOf({ componentName: 'x', name: 'X', compose: ['new-thing'] }, []), [
            { id: 'new-thing', name: 'NewThing' },
        ]);
        assert.equal(toComponentName('icon-tab-item'), 'IconTabItem');
    });

    it('единицы: px в rem и радиус с поправкой', () => {
        assert.equal(pxToRem(48), '3rem');
        assert.equal(adjustedRadius('var(--border-radius-m)', -2), 'calc(var(--border-radius-m) + -0.125rem)');
    });

    it('typographyPartFor: part меты или поле в имени параметра', () => {
        assert.equal(typographyPartFor('buttonFontSize'), 'fontSize');
        assert.equal(typographyPartFor('typoFontLetterSpacing'), 'letterSpacing');
        assert.equal(typographyPartFor('whatever', 'lineHeight'), 'lineHeight');
        assert.equal(typographyPartFor('buttonHeight'), undefined);
    });

    it('typographyVariableBase повторяет имена plasma-typo', () => {
        assert.equal(typographyVariableBase('header.h3.bold'), 'h3-bold');
        assert.equal(typographyVariableBase('header.h1.normal'), 'h1');
        assert.equal(typographyVariableBase('display.l.bold'), 'dspl-l-bold');
        assert.equal(typographyVariableBase('display.l.normal'), 'dspl-l');
        assert.equal(typographyVariableBase('text.m.medium'), 'text-m-medium');
        assert.equal(typographyVariableBase('body.s'), 'body-s');
        assert.equal(typographyVariableBase('constructor.m.bold'), 'constructor-m-bold');
        assert.equal(typographyVariableBase('header.h3.semibold'), 'h3-semibold');
        assert.equal(typographyVariableBase('text.m.toString'), 'text-m-toString');
    });

    it('colorVariableName: default опускается', () => {
        assert.equal(colorVariableName('text', 'default', 'primary'), '--text-primary');
        assert.equal(colorVariableName('surface', 'on-dark', 'solid-default'), '--on-dark-surface-solid-default');
    });

    it('имена экспортов ядра по манифесту или по умолчанию', () => {
        assert.equal(coreTokensExportName('TabItem', { coreTokensExport: 'tabsTokens' }), 'tabsTokens');
        assert.equal(coreTokensExportName('Button'), 'buttonTokens');
        assert.equal(coreConfigExportName('Skeleton', { coreConfigExport: 'lineSkeletonConfig' }), 'lineSkeletonConfig');
        assert.equal(coreConfigExportName('IconButton', {}), 'iconButtonConfig');
    });

    it('buildRuntimeRules: порядок перекрытия по общей фикстуре', () => {
        for (const example of overrideOrder) {
            const colorScheme = colorSchemeVariationName(example.variations);
            const order = variationTreeOrder(example.variations, (variation) => variation.name === colorScheme).map(({ name }) => name);
            const sources = sourcesOf(example);
            const { rules, skipped } = buildRuntimeRules(sources, order, keysOf(sources));
            assert.deepEqual(skipped, [], example.name);
            // Порядок хранения не влияет на правила.
            assert.deepEqual(buildRuntimeRules([...sources].reverse(), order, keysOf(sources)).rules, rules, example.name);
            for (const { selected, expected } of example.cases) {
                assert.deepEqual(applyRules(rules, selected), expected, `${example.name}: ${JSON.stringify(selected)}`);
            }
        }
    });

    it('buildRuntimeRules: инвариант первым, затем вариации и пересечения; члены в порядке дерева', () => {
        const { rules } = buildRuntimeRules(
            [
                { kind: 'invariant', when: {}, values: { labelPlacement: 'outer' } },
                { kind: 'combination', when: { view: 'accent', size: 'xs' }, values: { labelPlacement: 'none' } },
                { kind: 'variation', when: { view: 'accent' }, values: { labelPlacement: 'inner' } },
                { kind: 'variation', when: { pilled: true }, values: { labelPlacement: 'inner' } },
                { kind: 'variation', when: { size: 'xs' }, values: {} },
            ],
            ['size', 'pilled', 'view'],
            { labelPlacement: { values: ['none', 'outer', 'inner'], default: 'outer' } },
        );
        assert.deepEqual(rules, [
            { when: {}, props: { labelPlacement: 'outer' } },
            { when: { pilled: true }, props: { labelPlacement: 'inner' } },
            { when: { view: 'accent' }, props: { labelPlacement: 'inner' } },
            { when: { size: 'xs', view: 'accent' }, props: { labelPlacement: 'none' } },
        ]);
    });

    it('buildRuntimeRules отбрасывает значения вне списка и неизвестные ключи', () => {
        const { rules, skipped } = buildRuntimeRules(
            [
                { kind: 'variation', when: { size: 'xs' }, values: { labelPlacement: 'hidden', mode: 'x' } },
                { kind: 'invariant', when: {}, values: { labelPlacement: 'inner' } },
            ],
            ['size'],
            { labelPlacement: { values: ['none', 'outer', 'inner'], default: 'outer' } },
        );
        assert.deepEqual(rules, [{ when: {}, props: { labelPlacement: 'inner' } }]);
        assert.deepEqual(skipped, [
            { property: 'labelPlacement', value: 'hidden' },
            { property: 'mode', value: 'x' },
        ]);
    });

    it('colorSchemeVariationName: роль, без роли — имя view', () => {
        assert.equal(colorSchemeVariationName([{ name: 'view', colorScheme: false }, { name: 'tone', colorScheme: true }]), 'tone');
        assert.equal(colorSchemeVariationName([{ name: 'size', colorScheme: false }, { name: 'view', colorScheme: false }]), 'view');
        assert.equal(colorSchemeVariationName([{ name: 'size', colorScheme: false }]), undefined);
    });

    it('combinationMembersKey сортирует члены по кодовым единицам', () => {
        assert.equal(combinationMembersKey({ size: 'xs', labelPlacement: 'outer' }), 'labelPlacement=outer|size=xs');
        assert.equal(combinationMembersKey({ size: 'm', Tone: 'x', pilled: true }), 'Tone=x|pilled=true|size=m');
    });

    it('runtimeKeysOf берёт параметры enum со списком и значением по умолчанию', () => {
        const component = {
            componentName: 'TextField',
            params: [
                { paramName: 'labelPlacement', type: 'enum', id: 'labelPlacement', values: ['none', 'outer', 'inner'], default: 'outer' },
                { paramName: 'broken', type: 'enum', id: 'broken', values: [] },
                { paramName: 'textFieldHeight', type: 'dimension', id: 'height' },
            ],
        };
        assert.deepEqual(runtimeKeysOf(component), [
            { property: 'labelPlacement', name: 'labelPlacement', values: ['none', 'outer', 'inner'], default: 'outer' },
        ]);
        assert.deepEqual(runtimeKeysOf(undefined), []);
    });

    it('модуль не импортирует Node.js, ядро и код вне себя', () => {
        const directory = import.meta.dirname;
        for (const file of readdirSync(directory).filter((name) => name.endsWith('.ts') && !name.endsWith('.test.ts'))) {
            const source = readFileSync(join(directory, file), 'utf8');
            const specifiers = [
                ...source.matchAll(/(?:import|export)[^'";]*?from\s+['"]([^'"]+)['"]|\bimport\s*\(?\s*['"]([^'"]+)['"]/g),
            ].map((match) => match[1] ?? match[2]);
            for (const specifier of specifiers) {
                const allowed = specifier.startsWith('./') || specifier === '../data/web-adapter.json';
                assert.ok(allowed, `${file} импортирует ${specifier}`);
            }
            assert.doesNotMatch(source, /\bprocess\.|\bBuffer\b|require\(/, `${file} использует Node.js`);
        }
    });
});

describe('variationCoreProblem: допустимость вариации по пропу ядра', () => {
    const fixture = JSON.parse(
        readFileSync(join(import.meta.dirname, '__fixtures__', 'variation-core-rules.json'), 'utf8'),
    ) as {
        cases: Array<{
            name: string;
            coreProps: CoreProp[] | null;
            runtimeKeys: string[];
            variation: VariationCheckInput;
            expected: VariationProblem | null;
        }>;
    };

    for (const example of fixture.cases) {
        it(example.name, () => {
            const component: ApiMetaComponent = {
                componentName: 'Example',
                params: example.runtimeKeys.map((key) => ({
                    paramName: key,
                    id: key,
                    type: 'enum',
                    values: ['a'],
                    default: 'a',
                })),
                ...(example.coreProps ? { coreProps: example.coreProps } : {}),
            };
            assert.deepEqual(variationCoreProblem(component, example.variation) ?? null, example.expected);
        });
    }
});
