import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { readFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, it, mock } from 'node:test';

import { writeComponentEntries, type NativeConfig } from '../local/component-package.ts';
import { readComponentsMeta, type ApiMetaComponent, type NativeConfig as FetchedNativeConfig } from './component-source.ts';
import { Config } from './generator/componentBuilder/index.ts';
import { generateBaseFileStructure, generateComponentsFiles } from './generator/generate.ts';
import type { RuntimeRuleData } from './web-mapping/index.ts';

/**
 * Рантайм-пропсы в веб-генераторе: CSS-свойства (и пересечения) — в конфиг, значения `enum` — правилами в файл обёртки.
 * Данные идут тем же путём, что при генерации пакета: native-конфиги `.sdds/components` и API-мета ядра.
 */

const LABEL_PLACEMENT = { paramName: 'labelPlacement', type: 'enum', id: 'labelPlacement', values: ['none', 'outer', 'inner'], default: 'outer' };

const api = (componentName: string, runtime = true): ApiMetaComponent => ({
    componentName,
    params: [
        { paramName: `${componentName.charAt(0).toLowerCase()}${componentName.slice(1)}Height`, type: 'dimension', id: 'height' },
        { paramName: 'color', type: 'color', id: 'color' },
        ...(runtime ? [LABEL_PLACEMENT] : []),
    ],
});

const enumValue = (value: string) => ({ type: 'enum', value }) as never;
const height = (value: number) => ({ type: 'dimension', value });

/** TextField из постановки: вариации `view` (цветовая схема по роли), `size`, `labelPlacement`. */
const textField = (extra: Partial<NativeConfig> = {}): NativeConfig => ({
    props: {},
    bindings: [
        { name: 'view', type: 'view' as never, values: ['default', 'accent'], defaultValue: 'default' },
        { name: 'size', type: 'enum', values: ['m', 'xs'], defaultValue: 'm' },
        { name: 'labelPlacement', type: 'enum', values: ['outer', 'inner'], defaultValue: 'outer' },
    ],
    variations: [
        { id: 'm', binding: [{ name: 'size', value: 'm' }], props: { height: height(40) } },
        {
            id: 'outer',
            binding: [{ name: 'labelPlacement', value: 'outer' }],
            props: { height: height(48), labelPlacement: enumValue('none') },
        },
        {
            id: 'xs.outer',
            binding: [
                { name: 'size', value: 'xs' },
                { name: 'labelPlacement', value: 'outer' },
            ],
            props: { height: height(500), labelPlacement: enumValue('none') },
        },
        {
            id: 'xs.inner',
            binding: [
                { name: 'size', value: 'xs' },
                { name: 'labelPlacement', value: 'inner' },
            ],
            props: { labelPlacement: enumValue('none') },
        },
    ],
    ...extra,
});

let root: string;
let pathToDir: string;
let components: string;

beforeEach(async () => {
    root = await mkdtemp(join(tmpdir(), 'dsbuilder-runtime-'));
    pathToDir = join(root, 'package');
    components = join(root, 'components');
});

afterEach(async () => {
    mock.restoreAll();
    await rm(root, { recursive: true, force: true });
});

/** Пишет компоненты в пакет `.sdds/components`, собирает мету и генерирует их; возвращает предупреждения генератора. */
const generate = async (
    entries: Array<{ name: string; configs: Array<{ styleName: string; config: NativeConfig }> }>,
    apiMeta: ApiMetaComponent[],
) => {
    for (const { name, configs } of entries) writeComponentEntries(components, name, configs, false);
    const componentsMeta = await readComponentsMeta({ componentsDirectory: components, webAdapter: [], apiMeta });
    const warn = mock.method(console, 'warn', () => undefined);
    await generateBaseFileStructure({ pathToDir, packageName: 'base', packageVersion: '0.1.0', coreVersion: 'latest', hasComponents: true });
    await generateComponentsFiles({ pathToDir, componentsMeta });
    const warnings = warn.mock.calls.map((call) => String(call.arguments[0]));
    warn.mock.restore();
    return { componentsMeta, warnings };
};

const read = (...path: string[]) => readFile(join(pathToDir, 'src', 'components', ...path), 'utf8');

describe('рантайм-пропсы в генераторе', () => {
    it('порядок движка ядра стоит в блоке options каждого конфига, список вариаций — нет, обёртки берут component из ядра', async () => {
        await generate([{ name: 'TextField', configs: [{ styleName: 'default', config: textField() }] }], [api('TextField')]);

        assert.match(
            await read('TextField', 'TextField.config.ts'),
            /^export const config = \{\n {4}options: \{\n {8}invariantsFirst: true,\n {4}\},\n {4}defaults: \{/m,
        );
        assert.match(await read('TextField', 'TextField.ts'), /import \{ textFieldConfig, component, mergeConfig/);
        await assert.rejects(readFile(join(pathToDir, 'src', 'components', 'engine.ts'), 'utf8'));
    });

    it('пример из постановки: height в intersections и вариации, none — в правилах TextField.ts', async () => {
        await generate([{ name: 'TextField', configs: [{ styleName: 'default', config: textField() }] }], [api('TextField')]);
        const config = await read('TextField', 'TextField.config.ts');
        const wrapper = await read('TextField', 'TextField.ts');

        // CSS вариации и пересечения — в конфиге, рантайм-проп — нет.
        assert.match(config, /labelPlacement: \{\n {12}outer: css`\n {16}\$\{textFieldTokens\.textFieldHeight\}: 3rem;\n {12}`,/);
        assert.match(
            config,
            /intersections: \[\n {8}\{\n {12}size: 'xs',\n {12}labelPlacement: 'outer',\n {12}style: css`\n {16}\$\{textFieldTokens\.textFieldHeight\}: 31\.25rem;\n {12}`,\n {8}\},\n {4}\],\n\};/,
        );
        // Разделы в порядке перекрытия: инвариант, вариации, пересечения.
        assert.ok(config.indexOf('invariants: css`') < config.indexOf('variations: {'));
        assert.ok(config.indexOf('variations: {') < config.indexOf('intersections: ['));
        assert.doesNotMatch(config, /none|withRuntimeProps/);
        // Пересечение только с рантайм-пропом в конфиг не попадает.
        assert.doesNotMatch(config, /labelPlacement: 'inner'/);

        assert.equal(
            wrapper,
            `import { textFieldConfig, component, mergeConfig, withRuntimeProps, type RuntimeSpec } from '@salutejs/plasma-new-hope/styled-components';

import { config } from './TextField.config';

const runtime: RuntimeSpec = {
    keys: {
        labelPlacement: { values: ['none', 'outer', 'inner'], default: 'outer' },
    },
    rules: [
        { when: { labelPlacement: 'outer' }, props: { labelPlacement: 'none' } },
        { when: { size: 'xs', labelPlacement: 'inner' }, props: { labelPlacement: 'none' } },
        { when: { size: 'xs', labelPlacement: 'outer' }, props: { labelPlacement: 'none' } },
    ],
};

const mergedConfig = mergeConfig(textFieldConfig, config);
const TextFieldComponent = withRuntimeProps(component(mergedConfig), runtime, mergedConfig.defaults);

/**
 * ${''}
 */
export const TextField = TextFieldComponent;
`,
        );
        assert.doesNotMatch(wrapper, /height/i);
    });

    it('порядок вывода: цветовая схема по роли последней, пересечения по числу членов и ключу членов', async () => {
        const config = textField({
            variations: [
                { id: 'accent', binding: [{ name: 'view', value: 'accent' }], props: { color: { type: 'color', default: '#000000' } } },
                { id: 'm', binding: [{ name: 'size', value: 'm' }], props: { height: height(40) } },
                {
                    id: 'xs.inner.accent',
                    binding: [
                        { name: 'size', value: 'xs' },
                        { name: 'labelPlacement', value: 'inner' },
                        { name: 'view', value: 'accent' },
                    ],
                    props: { height: height(3) },
                },
                {
                    id: 'xs.accent',
                    binding: [
                        { name: 'size', value: 'xs' },
                        { name: 'view', value: 'accent' },
                    ],
                    props: { height: height(2) },
                },
                {
                    id: 'xs.outer',
                    binding: [
                        { name: 'size', value: 'xs' },
                        { name: 'labelPlacement', value: 'outer' },
                    ],
                    props: { height: height(1) },
                },
            ],
        });
        await generate([{ name: 'TextField', configs: [{ styleName: 'default', config }] }], [api('TextField')]);
        const output = await read('TextField', 'TextField.config.ts');

        const variationKeys = [...output.matchAll(/^ {8}(\w+): \{$/gm)].map((match) => match[1]);
        assert.deepEqual(variationKeys, ['size', 'labelPlacement', 'view']);
        // labelPlacement=outer|size=xs < size=xs|view=accent, трёхчленное — последним.
        const heights = [...output.matchAll(/textFieldHeight\}: ([\d.]+)rem;\n {12}`,\n {8}\},/g)].map((match) => match[1]);
        assert.deepEqual(heights, ['0.0625', '0.125', '0.1875']);
        assert.match(output, /\{\n {12}size: 'xs',\n {12}labelPlacement: 'inner',\n {12}view: 'accent',/);
    });

    it('флаговая вариация в пересечении: true в intersections и в when', async () => {
        const config = textField({
            bindings: [
                { name: 'size', type: 'enum', values: ['m', 'xs'], defaultValue: 'm' },
                { name: 'pilled', type: 'boolean' },
            ],
            variations: [
                {
                    id: 'xs.pilled',
                    binding: [
                        { name: 'size', value: 'xs' },
                        { name: 'pilled', value: true },
                    ],
                    props: { height: height(16), labelPlacement: enumValue('inner') },
                },
            ],
        });
        await generate([{ name: 'TextField', configs: [{ styleName: 'default', config }] }], [api('TextField')]);

        assert.match(await read('TextField', 'TextField.config.ts'), /size: 'xs',\n {12}pilled: true,\n {12}style: css`/);
        assert.match(
            await read('TextField', 'TextField.ts'),
            /\{ when: \{ size: 'xs', pilled: true \}, props: \{ labelPlacement: 'inner' \} \},/,
        );
    });

    it('значения цветовой схемы из view выгрузки components fetch: CSS в variations, пересечение со схемой в правилах', async () => {
        // Форма вывода NativeConfigAssembler (frontend-kt): значения схемы — в корневом `view`, пересечения со схемой —
        // в `variations[].view`; ключ записи — authoredId значения, стиль — в `binding` записи. Тип вариации схемы — `enum`
        // при назначенной роли (как `counter` в sdds_sbcom), поэтому схему видно только по `binding` записей `view`.
        const fetched: FetchedNativeConfig = {
            props: {},
            view: {
                'text-field-view-default': {
                    props: { color: { type: 'color', default: '#000000' } },
                    binding: [{ name: 'view', value: 'default' }],
                },
                'text-field-view-accent': {
                    props: { color: { type: 'color', default: '#ff0000' } },
                    binding: [{ name: 'view', value: 'accent' }],
                },
            },
            bindings: [
                { name: 'view', type: 'enum', values: ['default', 'accent'], defaultValue: 'default' },
                { name: 'size', type: 'enum', values: ['m', 'xs'], defaultValue: 'm' },
            ],
            variations: [
                { id: 'm', binding: [{ name: 'size', value: 'm' }], props: { height: height(40) }, view: {} },
                {
                    id: 'xs',
                    binding: [{ name: 'size', value: 'xs' }],
                    props: { height: height(24) },
                    view: {
                        'text-field-xs-accent': {
                            props: { labelPlacement: enumValue('none') },
                            binding: [{ name: 'view', value: 'accent' }],
                        },
                    },
                },
            ],
        };
        const { componentsMeta } = await generate(
            [{ name: 'TextField', configs: [{ styleName: 'default', config: fetched as never }] }],
            [api('TextField')],
        );
        const config = await read('TextField', 'TextField.config.ts');
        const wrapper = await read('TextField', 'TextField.ts');

        assert.equal(componentsMeta[0].sources.configs[0].config.colorSchemeVariationID, 'view');
        assert.match(config, /view: \{\n {12}default: css`\n {16}\$\{textFieldTokens\.color\}: #000000;\n {12}`,\n {12}accent: css`\n {16}\$\{textFieldTokens\.color\}: #ff0000;\n {12}`,/);
        // Ключи записей не становятся стилями.
        assert.doesNotMatch(config, /text-field-/);
        // Вариация схемы — последней, хотя в выгрузке объявлена первой.
        assert.deepEqual([...config.matchAll(/^ {8}(\w+): \{$/gm)].map((match) => match[1]), ['size', 'view']);
        assert.match(wrapper, /\{ when: \{ size: 'xs', view: 'accent' \}, props: \{ labelPlacement: 'none' \} \},/);
    });

    it('флаг включён по умолчанию: defaults с булевым true, правило флага применяется к <C /> и к <C pilled />', async () => {
        const config = textField({
            bindings: [
                { name: 'size', type: 'enum', values: ['m', 'xs'], defaultValue: 'm' },
                { name: 'pilled', type: 'boolean', defaultValue: true },
            ],
            variations: [{ id: 'pilled', binding: [{ name: 'pilled', value: true }], props: { labelPlacement: enumValue('inner') } }],
        });
        const { componentsMeta } = await generate([{ name: 'TextField', configs: [{ styleName: 'default', config }] }], [api('TextField')]);
        const output = await read('TextField', 'TextField.config.ts');

        const defaultsBlock = output.match(/defaults: \{\n([^}]*)\n {4}\}/)?.[1] ?? '';
        assert.match(defaultsBlock, /^ {8}pilled: true,$/m);
        assert.match(defaultsBlock, /^ {8}size: 'm',$/m);
        const defaults = new Function(`return {${defaultsBlock}};`)() as Record<string, unknown>;
        assert.deepEqual(defaults, { size: 'm', pilled: true });

        const spec = new Config(componentsMeta[0]).getRuntimeSpec()!;
        assert.deepEqual(spec.rules, [{ when: { pilled: true }, props: { labelPlacement: 'inner' } }]);
        // Семантика resolveRuntimeProps ядра: пропсы дополняются defaults, флаг сравнивается с true строго.
        const resolve = (props: Record<string, unknown>) => {
            const merged: Record<string, unknown> = { ...props };
            for (const [key, value] of Object.entries(defaults)) {
                if (merged[key] === undefined || merged[key] === null || merged[key] === '') merged[key] = value;
            }
            let labelPlacement = spec.keys.labelPlacement.default;
            for (const rule of spec.rules) {
                const matches = Object.entries(rule.when).every(([key, value]) =>
                    value === true ? merged[key] === true : value === false ? !merged[key] : merged[key] === value,
                );
                if (matches) labelPlacement = rule.props.labelPlacement ?? labelPlacement;
            }
            return labelPlacement;
        };
        assert.equal(resolve({}), 'inner');
        assert.equal(resolve({ pilled: true }), 'inner');
        assert.equal(resolve({ pilled: false }), 'outer');
    });

    it('выключенный по умолчанию флаг (defaultValue false) в defaults не выводится', async () => {
        const config = textField({
            bindings: [
                { name: 'size', type: 'enum', values: ['m', 'xs'], defaultValue: 'm' },
                { name: 'pilled', type: 'boolean', defaultValue: false },
            ],
            variations: [{ id: 'pilled', binding: [{ name: 'pilled', value: true }], props: { height: height(16) } }],
        });
        await generate([{ name: 'TextField', configs: [{ styleName: 'default', config }] }], [api('TextField')]);
        const output = await read('TextField', 'TextField.config.ts');

        assert.match(output, /defaults: \{\n {8}size: 'm',\n {4}\}/);
        assert.match(output, /pilled: \{\n {12}true: css`/);
    });

    it('недопустимое значение не попадает в правила, генератор предупреждает с компонентом, свойством и значением', async () => {
        const config = textField({
            variations: [{ id: 'm', binding: [{ name: 'size', value: 'm' }], props: { labelPlacement: enumValue('hidden') } }],
        });
        const { warnings } = await generate([{ name: 'TextField', configs: [{ styleName: 'default', config }] }], [api('TextField')]);

        const wrapper = await read('TextField', 'TextField.ts');
        assert.doesNotMatch(wrapper, /hidden/);
        assert.match(wrapper, /rules: \[\],/);
        assert.ok(
            warnings.some((line) => /TextField/.test(line) && /labelPlacement/.test(line) && /"hidden"/.test(line)),
            warnings.join('\n'),
        );
    });

    it('без рантайм-пропа в API-мете обёртка прежняя и не импортирует withRuntimeProps', async () => {
        await generate([{ name: 'TextField', configs: [{ styleName: 'default', config: textField() }] }], [api('TextField', false)]);

        assert.equal(
            await read('TextField', 'TextField.ts'),
            `import { textFieldConfig, component, mergeConfig } from '@salutejs/plasma-new-hope/styled-components';

import { config } from './TextField.config';

const mergedConfig = mergeConfig(textFieldConfig, config);
const TextFieldComponent = component(mergedConfig);

/**
 * ${''}
 */
export const TextField = TextFieldComponent;
`,
        );
    });

    it('условный шаблон: у каждого appearance свои правила и свой withRuntimeProps', async () => {
        const clear = textField({ variations: [{ id: 'm', binding: [{ name: 'size', value: 'm' }], props: { labelPlacement: enumValue('inner') } }] });
        await generate(
            [{ name: 'TextField', configs: [{ styleName: 'default', config: textField() }, { styleName: 'clear', config: clear }] }],
            [api('TextField')],
        );
        const wrapper = await read('TextField', 'TextField.ts');

        assert.match(wrapper, /import \{ textFieldConfig, component, mergeConfig, createConditionalComponent, withRuntimeProps, type RuntimeSpec \} from '@salutejs\/plasma-new-hope\/styled-components';/);
        assert.match(wrapper, /const runtimeDefault: RuntimeSpec = \{[\s\S]*?\{ when: \{ labelPlacement: 'outer' \}, props: \{ labelPlacement: 'none' \} \},[\s\S]*?\};/);
        assert.match(wrapper, /const runtimeClear: RuntimeSpec = \{[\s\S]*?rules: \[\n {8}\{ when: \{ size: 'm' \}, props: \{ labelPlacement: 'inner' \} \},\n {4}\],\n\};/);
        assert.match(
            wrapper,
            /export const TextFieldDefault = withRuntimeProps\(component\(mergedDefaultConfig\), runtimeDefault, mergedDefaultConfig\.defaults\);/,
        );
        assert.match(
            wrapper,
            /export const TextFieldClear = withRuntimeProps\(component\(mergedClearConfig\), runtimeClear, mergedClearConfig\.defaults\);/,
        );
    });

    it('дженерик и дженерик-условный шаблоны оборачивают внутренний component и сохраняют параметр типа', async () => {
        const select = textField();
        await generate([{ name: 'Select', configs: [{ styleName: 'default', config: select }] }], [api('Select')]);
        const single = await read('Select', 'Select.tsx');
        assert.match(single, /fixedForwardRef, withRuntimeProps, type RuntimeSpec \} from '@salutejs\/plasma-new-hope\/styled-components';/);
        assert.match(single, /const SelectComponent = withRuntimeProps\(component\(mergedConfig\), runtime, mergedConfig\.defaults\);/);
        assert.match(single, /export const Select = fixedForwardRef\(SelectWithoutRef\);/);
        assert.match(single, /export type SelectProps<T extends SelectItemOption>/);

        await generate(
            [{ name: 'Select', configs: [{ styleName: 'default', config: select }, { styleName: 'clear', config: select }] }],
            [api('Select')],
        );
        const conditional = await read('Select', 'Select.tsx');
        assert.match(conditional, /createConditionalComponent, withRuntimeProps, type RuntimeSpec \}/);
        assert.match(conditional, /const SelectDefault = withRuntimeProps\(component\(mergedDefaultConfig\), runtimeDefault, mergedDefaultConfig\.defaults\);/);
        assert.match(conditional, /const SelectClear = withRuntimeProps\(component\(mergedClearConfig\), runtimeClear, mergedClearConfig\.defaults\);/);
        assert.match(conditional, /const SelectWithoutRef = <T extends SelectItemOption>/);
    });

    it('обёртка оформлений (Tabs) собирает обёрнутые компоненты', async () => {
        const tabs = textField();
        await generate(
            [{ name: 'Tabs', configs: [{ styleName: 'horizontal', config: tabs }, { styleName: 'vertical', config: tabs }] }],
            [api('Tabs')],
        );
        const wrapper = await read('Tabs', 'Tabs.tsx');

        assert.match(wrapper, /verticalTabsConfig, component, mergeConfig, withRuntimeProps, type RuntimeSpec \} from '@salutejs\/plasma-new-hope\/styled-components';/);
        assert.match(
            wrapper,
            /export const HorizontalTabs = withRuntimeProps\(component\(mergedHorizontalTabsConfig\), runtimeHorizontalTabs, mergedHorizontalTabsConfig\.defaults\);/,
        );
        assert.match(
            wrapper,
            /export const VerticalTabs = withRuntimeProps\(component\(mergedVerticalTabsConfig\), runtimeVerticalTabs, mergedVerticalTabsConfig\.defaults\);/,
        );
        assert.match(wrapper, /return <HorizontalTabs ref=\{ref\}/);
    });

    it('пустой компонент получает withRuntimeProps с пустыми правилами', async () => {
        await generate(
            [{ name: 'TextField', configs: [{ styleName: 'default', config: { props: {}, bindings: [], variations: [] } }] }],
            [api('TextField')],
        );
        const wrapper = await read('TextField', 'TextField.ts');

        assert.match(wrapper, /const runtime: RuntimeSpec = \{\n {4}keys: \{\n {8}labelPlacement: \{ values: \['none', 'outer', 'inner'\], default: 'outer' \},\n {4}\},\n {4}rules: \[\],\n\};/);
        assert.match(wrapper, /const mergedConfig = mergeConfig\(textFieldConfig\);\nconst TextFieldComponent = withRuntimeProps\(component\(mergedConfig\), runtime, mergedConfig\.defaults\);/);
    });

    it('Mask и NumberFormat получают поведение через обёрнутый TextField', async () => {
        const empty = { props: {}, bindings: [], variations: [] };
        await generate(
            [
                { name: 'TextField', configs: [{ styleName: 'default', config: textField() }] },
                { name: 'Mask', configs: [{ styleName: 'default', config: empty }] },
                { name: 'NumberFormat', configs: [{ styleName: 'default', config: empty }] },
            ],
            [api('TextField')],
        );

        assert.match(await read('TextField', 'TextField.ts'), /withRuntimeProps\(component\(mergedConfig\)/);
        // Шаблоны копируются как есть: ref и тип идут через `ComponentProps<typeof TextField>`, его сохраняет withRuntimeProps.
        assert.match(await read('Mask', 'Mask.ts'), /composeMask\(TextField as ForwardRefExoticComponent<ComponentProps<typeof TextField>>\)/);
        assert.match(await read('NumberFormat', 'NumberFormat.ts'), /import \{ TextField \} from '\.\.\/TextField';/);
    });

    it('ручной шаблон с рантайм-пропом в API копируется без правил с предупреждением', async () => {
        const { warnings } = await generate(
            [{ name: 'Toast', configs: [{ styleName: 'default', config: textField() }] }],
            [api('Toast')],
        );

        const template = readFileSync(join(import.meta.dirname, 'generator', 'templates', 'Toast', 'Toast.tsx'), 'utf8');
        assert.equal(await read('Toast', 'Toast.tsx'), template);
        assert.ok(warnings.some((line) => /Toast/.test(line) && /manual template/.test(line)), warnings.join('\n'));
    });
});

/** Пример общей фикстуры порядка перекрытия. */
interface OverrideOrderExample {
    name: string;
    variations: Array<{ name: string; colorScheme: boolean }>;
    invariant: Record<string, string>;
    styles: Record<string, Record<string, string>>;
    combinations: Array<{ members: Record<string, string>; values: Record<string, string> }>;
    cases: Array<{ selected: Record<string, string>; expected: Record<string, string> }>;
}

const applyRules = (rules: RuntimeRuleData[], selected: Record<string, string>) => {
    const result: Record<string, string> = {};
    for (const rule of rules) {
        if (Object.entries(rule.when).every(([variation, style]) => selected[variation] === String(style))) {
            Object.assign(result, rule.props);
        }
    }
    return result;
};

describe('порядок перекрытия по общей фикстуре через модель генератора', () => {
    const examples = JSON.parse(
        readFileSync(join(import.meta.dirname, 'web-mapping', '__fixtures__', 'override-order.json'), 'utf8'),
    ) as OverrideOrderExample[];

    for (const example of examples) {
        it(example.name, async () => {
            const dir = await mkdtemp(join(tmpdir(), 'dsbuilder-order-'));
            try {
                // Все стили, упомянутые в примере, по вариациям.
                const stylesOf = new Map<string, Set<string>>(example.variations.map(({ name }) => [name, new Set<string>()]));
                const mention = (variation: string, style: string) => stylesOf.get(variation)!.add(style);
                Object.keys(example.styles).forEach((key) => mention(...(key.split('=') as [string, string])));
                example.combinations.forEach(({ members }) => Object.entries(members).forEach(([v, s]) => mention(v, s)));
                example.cases.forEach(({ selected }) => Object.entries(selected).forEach(([v, s]) => mention(v, s)));

                const values = new Set<string>();
                const collect = (record: Record<string, string>) => Object.values(record).forEach((value) => values.add(value));
                collect(example.invariant);
                Object.values(example.styles).forEach(collect);
                example.combinations.forEach(({ values: record }) => collect(record));
                const props = (record: Record<string, string>) =>
                    Object.fromEntries(Object.entries(record).map(([key, value]) => [key, enumValue(value)]));

                const native: NativeConfig = {
                    props: props(example.invariant),
                    bindings: example.variations.map(({ name, colorScheme }) => ({
                        name,
                        type: (colorScheme ? 'view' : 'enum') as never,
                        values: [...stylesOf.get(name)!],
                    })),
                    variations: [
                        ...Object.entries(example.styles).map(([key, record]) => {
                            const [name, value] = key.split('=');
                            return { id: key, binding: [{ name, value }], props: props(record) };
                        }),
                        ...example.combinations.map(({ members, values: record }, index) => ({
                            id: `combination-${index}`,
                            binding: Object.entries(members).map(([name, value]) => ({ name, value })),
                            props: props(record),
                        })),
                    ],
                };
                writeComponentEntries(dir, 'Example', [{ styleName: 'default', config: native }], false);
                const keys = [...new Set(example.cases.flatMap(({ expected }) => Object.keys(expected)))];
                const runtimeParams = (keys.length ? keys : ['labelPlacement']).map((key) => ({
                    paramName: key,
                    type: 'enum',
                    id: key,
                    values: [...values],
                    default: [...values][0] ?? 'none',
                }));
                const [meta] = await readComponentsMeta({
                    componentsDirectory: dir,
                    webAdapter: [],
                    apiMeta: [{ componentName: 'Example', params: runtimeParams }],
                });
                const spec = new Config(meta).getRuntimeSpec()!;

                assert.deepEqual(spec.skipped, []);
                for (const { selected, expected } of example.cases) {
                    assert.deepEqual(applyRules(spec.rules, selected), expected, JSON.stringify(selected));
                }
            } finally {
                await rm(dir, { recursive: true, force: true });
            }
        });
    }
});
