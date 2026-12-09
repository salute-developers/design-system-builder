import assert from 'node:assert/strict';
import { test } from 'node:test';
import { PNG } from 'pngjs';
import { compareCaptures, parseTokens } from './compare.ts';
import type { Capture } from './compare.ts';
import { hiddenArgs, includeArg, satisfy } from './conditions.ts';
import { mapPair } from './mapping.ts';
import { buildMatrix } from './matrix.ts';
import { clipArea, combineStatus, overlayMissing, overlayResult } from './overlay.ts';
import { componentConfigs, withDefaults } from './components.ts';
import type { BuilderComponentModel, StoryArgType, StoryMeta } from './types.ts';

// Аргументы TextField из plasma-sb-utils (components/TextField/meta.ts), сокращённо.
const textFieldArgTypes: StoryArgType[] = [
    { name: 'view', kind: 'enum', options: ['default', 'positive', 'warning', 'negative'] },
    { name: 'size', kind: 'enum', options: ['xl', 'l', 'm', 's', 'xs'] },
    { name: 'labelPlacement', kind: 'enum', options: ['outer', 'inner'] },
    { name: 'appearance', kind: 'enum', options: ['default', 'clear'] },
    { name: 'hasDivider', kind: 'boolean', condition: { arg: 'appearance', eq: 'clear' } },
    { name: 'disabled', kind: 'boolean' },
    { name: 'required', kind: 'boolean', condition: { arg: 'optional', truthy: false } },
    { name: 'hasRequiredIndicator', kind: 'boolean', condition: { arg: 'required', truthy: true } },
    { name: 'optional', kind: 'boolean', condition: { arg: 'required', truthy: false } },
    { name: 'hasHint', kind: 'boolean' },
    { name: 'hintView', kind: 'enum', options: ['default'], condition: { arg: 'hasHint', truthy: true } },
    { name: 'hintSize', kind: 'enum', options: ['m', 's'], condition: { arg: 'hasHint', truthy: true } },
    { name: 'label', kind: 'other' },
];

const textFieldStory: StoryMeta = {
    storyId: 'data-entry-textfield--default',
    argTypes: textFieldArgTypes,
    initialArgs: {
        view: 'default',
        size: 'l',
        labelPlacement: 'outer',
        appearance: 'default',
        hasDivider: false,
        disabled: false,
        required: false,
        hasRequiredIndicator: false,
        optional: false,
        hasHint: true,
        hintView: 'default',
        hintSize: 'm',
        label: 'Лейбл',
    },
};

const textFieldBuilder: BuilderComponentModel = {
    configurations: ['default', 'clear'],
    variations: {
        view: ['default', 'positive', 'warning', 'negative'],
        size: ['l', 'xl', 'm', 's', 'xs'],
        labelPlacement: ['outer', 'inner'],
        chipView: ['default', 'secondary', 'accent', 'positive', 'warning', 'negative'],
        hintView: ['default'],
        hintSize: ['m', 's'],
    },
    variationLabels: {},
    defaults: { view: 'default', size: 'l', labelPlacement: 'outer', chipView: 'default', hintView: 'default', hintSize: 'm' },
    args: [
        { name: 'hasDivider', label: 'Has divider', kind: 'boolean', value: false },
        { name: 'disabled', label: 'Disabled', kind: 'boolean', value: false },
        { name: 'required', label: 'Required', kind: 'boolean', value: false },
        { name: 'hasRequiredIndicator', label: 'Has required indicator', kind: 'boolean', value: false },
        { name: 'optional', label: 'Optional', kind: 'boolean', value: false },
        { name: 'hasHint', label: 'Has hint', kind: 'boolean', value: false },
        { name: 'label', label: 'Label', kind: 'text', value: 'Label' },
    ],
    stories: ['Default'],
};

test('условие: проверки truthy, eq, neq, exists и источник global', () => {
    assert.equal(includeArg(undefined, {}), true);
    assert.equal(includeArg({ arg: 'a' }, { a: 1 }), true);
    assert.equal(includeArg({ arg: 'a', truthy: false }, { a: 1 }), false);
    assert.equal(includeArg({ arg: 'a', eq: 'clear' }, { a: 'clear' }), true);
    assert.equal(includeArg({ arg: 'a', neq: 'clear' }, { a: 'clear' }), false);
    assert.equal(includeArg({ arg: 'a', exists: true }, {}), false);
    assert.equal(includeArg({ global: 'theme', eq: 'dark' }, {}, { theme: 'dark' }), true);
    assert.throws(() => includeArg({ arg: 'a', global: 'b' }, {}));
    assert.throws(() => includeArg({ arg: 'a', eq: 1, neq: 2 }, {}));
});

test('условие: hasDivider включается оформлением clear', () => {
    const args = satisfy('hasDivider', true, textFieldArgTypes, textFieldStory.initialArgs);
    assert.equal(args?.appearance, 'clear');
    assert.equal(args?.hasDivider, true);
});

test('условие: взаимоисключающие optional и hasRequiredIndicator, взаимная ссылка без зацикливания', () => {
    const optional = satisfy('optional', true, textFieldArgTypes, textFieldStory.initialArgs);
    assert.equal(optional?.required, false);
    const indicator = satisfy('hasRequiredIndicator', true, textFieldArgTypes, textFieldStory.initialArgs);
    assert.equal(indicator?.required, true);
    assert.equal(indicator?.optional, false);
    // required=true при optional=true недостижимо без снятия optional: решатель меняет optional, а не зацикливается.
    const required = satisfy('required', true, textFieldArgTypes, { ...textFieldStory.initialArgs, optional: true });
    assert.equal(required?.optional, false);
});

test('условие: hintView и hintSize видны только при hasHint', () => {
    const args = satisfy('hintSize', 's', textFieldArgTypes, { ...textFieldStory.initialArgs, hasHint: false });
    assert.equal(args?.hasHint, true);
    assert.deepEqual(hiddenArgs(textFieldArgTypes, { ...textFieldStory.initialArgs, hasHint: false }).sort(), [
        'hasDivider',
        'hasRequiredIndicator',
        'hintSize',
        'hintView',
    ]);
});

test('сопоставление: оформление, вариация без аргумента, значения по умолчанию, скрытые аргументы', () => {
    const mapping = mapPair('TextField', textFieldStory, textFieldBuilder, 'Default');
    const kinds = mapping.findings.map((finding) => `${finding.kind}:${finding.subject}`);
    assert.ok(kinds.includes('appearance-not-passed:appearance'));
    assert.ok(kinds.includes('variation-missing-in-storybook:chipView'));
    assert.ok(kinds.includes('default-differs:hasHint'));
    assert.ok(kinds.includes('default-differs:label'));
    assert.ok(kinds.includes('hidden-arg-passed:hasDivider'));
    assert.deepEqual(mapping.variationStyles.size?.[0], 'l');
    assert.equal(mapping.baseArgs.label, 'Лейбл');
    assert.deepEqual(mapping.appearances, ['default', 'clear']);
});

test('сопоставление: псевдоним storyVariant, проп только в Storybook, стиль только в Storybook', () => {
    const story: StoryMeta = {
        storyId: 'select',
        argTypes: [
            { name: 'variant', kind: 'enum', options: ['normal', 'tight'] },
            { name: 'size', kind: 'enum', options: ['l', 'm'] },
            { name: 'stretch', kind: 'boolean' },
        ],
        initialArgs: { variant: 'normal', size: 'm', stretch: false },
    };
    const builder: BuilderComponentModel = {
        configurations: ['default'],
        variations: { size: ['m'] },
        variationLabels: {},
        defaults: { size: 'm' },
        args: [{ name: 'variant', label: 'Story variant', kind: 'enum', options: ['normal', 'tight'], value: 'normal' }],
        stories: ['Default'],
    };
    const mapping = mapPair('Select', story, builder, 'Default');
    assert.ok(mapping.builderArgs.variant);
    const kinds = mapping.findings.map((finding) => `${finding.kind}:${finding.subject}`);
    assert.ok(kinds.includes('prop-missing-in-builder:stretch'));
    assert.ok(kinds.includes('style-missing-in-builder:size=l'));
});

test('матрица пары TextField Default: сочетания, прочие вариации, пропсы и состояния', () => {
    const mapping = mapPair('TextField', textFieldStory, textFieldBuilder, 'Default');
    const { points } = buildMatrix(mapping, ['view', 'size']);
    const count = (kind: string) => points.filter((point) => point.kind === kind).length;
    assert.equal(count('combination'), 4 * 5 * 2);
    assert.equal(count('state'), 4 * 5 * 3);
    // labelPlacement и hintSize — по одному стилю не по умолчанию; chipView без аргумента и hintView с одним стилем — нет.
    assert.equal(count('variation'), 2);
    // Булевы пропсы: по одному значению, отличному от исходного.
    assert.equal(count('prop'), 6);
    const clear = points.filter((point) => point.appearance === 'clear');
    assert.ok(clear.every((point) => point.explainedBy === 'appearance-not-passed'));
    const divider = points.find((point) => point.kind === 'prop' && point.args.hasDivider === true);
    assert.equal(divider?.appearance, 'clear');
    const both = points.find((point) => point.args.optional === true && point.args.hasRequiredIndicator === true);
    assert.equal(both, undefined);
});

test('полный перебор расширяет сочетания, сохраняя точки состояний и исходную точку сценариев', () => {
    const mapping = mapPair('TextField', textFieldStory, textFieldBuilder, 'Default');
    const regular = buildMatrix(mapping, ['view', 'size']);
    const full = buildMatrix(mapping, ['view', 'size'], true);
    const states = (points: typeof full.points) => points.filter((point) => point.kind === 'state').map((point) => point.id);
    assert.equal(full.points.filter((point) => point.kind === 'combination').length, 0);
    // Проп, который условие Storybook в сочетании не допускает (hintSize без hasHint), не задаётся, а не отбрасывает
    // сочетание целиком; одинаковые точки не повторяются.
    const fullPoints = full.points.filter((point) => point.kind === 'full');
    assert.ok(fullPoints.length > regular.points.filter((point) => point.kind === 'combination').length);
    assert.equal(new Set(fullPoints.map((point) => point.id)).size, fullPoints.length);
    const byName = new Map(mapping.argTypes.map((argType) => [argType.name, argType]));
    for (const point of fullPoints) {
        for (const [name, value] of Object.entries(point.args)) {
            if (value !== mapping.baseArgs[name]) assert.ok(includeArg(byName.get(name)?.condition, point.args), name);
        }
    }
    assert.deepEqual(states(full.points), states(regular.points));
    assert.ok(full.scenarioBase);
    assert.deepEqual(full.scenarioBase, regular.scenarioBase);
    assert.deepEqual(
        regular.scenarioBase,
        regular.points.find((point) => point.kind === 'combination' && point.appearance === mapping.defaultAppearance),
    );
});

test('закреплённый аргумент входит во все точки и не перебирается; пустой список состояний убирает точки состояний', () => {
    const mapping = mapPair('TextField', textFieldStory, textFieldBuilder, 'Default', { disabled: true, size: 'l' });
    assert.equal(mapping.baseArgs.disabled, true);
    assert.ok(!mapping.props.some((prop) => prop.name === 'disabled'));
    assert.ok(!mapping.findings.some((finding) => finding.kind === 'default-differs' && finding.subject === 'disabled'));
    const sizeVariation = Object.keys(mapping.variationStyles).find((name) => name.toLowerCase() === 'size')!;
    assert.deepEqual(mapping.variationStyles[sizeVariation], ['l']);
    const { points } = buildMatrix(mapping, ['view', 'size'], false, []);
    assert.equal(points.filter((point) => point.kind === 'state').length, 0);
    assert.ok(points.every((point) => point.args.disabled === true && point.args.size === 'l'));
});

const png = (width: number, height: number, rgba: [number, number, number, number]) => {
    const image = new PNG({ width, height });
    for (let index = 0; index < width * height; index += 1) image.data.set(rgba, index * 4);
    return PNG.sync.write(image);
};

test('сравнение: расхождение переменной отступа с привязкой к свойству', () => {
    const base: Capture = {
        png: png(10, 10, [255, 255, 255, 255]),
        variables: { '--plasma-textfield-padding': '16px' },
        nodes: [{ path: 'div', styles: { 'padding-left': '16px', color: 'rgb(0, 0, 0)' } }],
    };
    const builder: Capture = {
        ...base,
        variables: { '--plasma-textfield-padding': '14px' },
        nodes: [{ path: 'div', styles: { 'padding-left': '14px', color: 'rgb(1, 1, 1)' } }],
    };
    const map = new Map([['--plasma-textfield-padding', { paramName: 'textFieldPadding', id: 'padding' }]]);
    const result = compareCaptures(base, builder, map, 0.01, new Set(['rgb(0, 0, 0)|rgb(1, 1, 1)']));
    assert.equal(result.status, 'diff');
    assert.deepEqual(result.variableDiffs[0], {
        name: '--plasma-textfield-padding',
        storybook: '16px',
        builder: '14px',
        paramName: 'textFieldPadding',
        property: 'padding',
    });
    assert.equal(result.styleDiffs.find((diff) => diff.property === 'color')?.theme, true);
    assert.equal(compareCaptures(base, base, map, 0.01).status, 'match');
});

test('сравнение: только тема, шрифт по первому семейству, переменная одной стороны', () => {
    const left: Capture = {
        png: png(4, 4, [0, 0, 0, 255]),
        variables: { '--plasma-x-color': 'rgb(26, 158, 50)', '--plasma-x-font-family': "'SB Sans Text',sans-serif" },
        nodes: [{ path: 'div', styles: { 'font-family': '"SB Sans Text", Helvetica, Arial, sans-serif' } }],
    };
    const right: Capture = {
        png: png(4, 4, [0, 0, 0, 255]),
        variables: {
            '--plasma-x-color': 'rgb(16, 142, 38)',
            '--plasma-x-font-family': '"SB Sans Text", sans-serif',
            '--plasma-x-hover': 'rgb(1, 1, 1)',
        },
        nodes: [{ path: 'div', styles: { 'font-family': '"SB Sans Text", sans-serif' } }],
    };
    const result = compareCaptures(left, right, new Map(), 0.001, new Set(['rgb(26, 158, 50)|rgb(16, 142, 38)']));
    assert.equal(result.status, 'theme');
    assert.equal(result.styleDiffs.length, 0);
    assert.deepEqual(
        result.variableDiffs.map((diff) => [diff.name, Boolean(diff.theme), Boolean(diff.oneSided)]),
        [
            ['--plasma-x-color', true, false],
            ['--plasma-x-hover', false, true],
        ],
    );
});

test('сравнение: разница снимков при расхождении темы — «тема и пиксели», а не «только из-за темы»', () => {
    const left: Capture = {
        png: png(4, 4, [255, 0, 0, 255]),
        variables: { '--plasma-x-color': 'rgb(26, 158, 50)' },
        nodes: [{ path: 'div', styles: {} }],
    };
    const right: Capture = {
        png: png(4, 4, [0, 0, 255, 255]),
        variables: { '--plasma-x-color': 'rgb(16, 142, 38)' },
        nodes: [{ path: 'div', styles: {} }],
    };
    const themePairs = new Set(['rgb(26, 158, 50)|rgb(16, 142, 38)']);
    const result = compareCaptures(left, right, new Map(), 0.001, themePairs);
    assert.equal(result.status, 'theme-pixels');
    assert.ok(result.diffPng);
    assert.equal(compareCaptures(left, { ...right, png: left.png }, new Map(), 0.001, themePairs).status, 'theme');
    assert.equal(combineStatus('theme-pixels', { status: 'theme' }), 'theme-pixels');
    assert.equal(combineStatus('theme', { status: 'theme-pixels' }), 'theme-pixels');
    assert.equal(combineStatus('theme-pixels', { status: 'diff' }), 'diff');
});

test('сравнение: снимки разного размера и узлы только на одной стороне', () => {
    const left: Capture = { png: png(10, 10, [0, 0, 0, 255]), variables: {}, nodes: [{ path: 'div', styles: {} }] };
    const right: Capture = {
        png: png(12, 10, [0, 0, 0, 255]),
        variables: {},
        nodes: [{ path: 'div', styles: {} }, { path: 'div>span', styles: {} }],
    };
    const result = compareCaptures(left, right, new Map(), 0.5);
    assert.equal(result.size.builder, '12×10');
    assert.deepEqual(result.missingNodes, [{ side: 'storybook', path: 'div>span' }]);
});

test('токены ядра: ключ → переменная', () => {
    const tokens = parseTokens("export const tokens = {\n    buttonColor: '--plasma-button-color',\n    x: \"--y\",\n};\n");
    assert.equal(tokens.get('buttonColor'), '--plasma-button-color');
    assert.equal(tokens.get('x'), '--y');
});

test('слой: «слой не открыт» со стороной, итог точки — худший из статусов поля и слоя', () => {
    assert.equal(overlayMissing({ storybook: true, builder: true }), undefined);
    assert.equal(overlayMissing({ storybook: true, builder: false }), 'Слой не открыт: билдер');
    assert.equal(overlayMissing({ storybook: false, builder: true }), 'Слой не открыт: Storybook');
    assert.equal(overlayMissing({ storybook: false, builder: false }), 'Слой не открыт: Storybook и билдер');
    assert.equal(combineStatus('match'), 'match');
    assert.equal(combineStatus('match', { status: 'error', error: 'Слой не открыт: билдер' }), 'error');
    assert.equal(combineStatus('diff', { status: 'theme' }), 'diff');
    assert.equal(combineStatus('theme', { status: 'diff' }), 'diff');
    assert.equal(combineStatus('error', { status: 'match' }), 'error');
});

test('слой: расхождение высоты пункта списка отдельным блоком с пометкой обрезки', () => {
    const left: Capture = {
        png: png(10, 10, [255, 255, 255, 255]),
        variables: { '--plasma-dropdown-item-height': '40px' },
        nodes: [{ path: 'div', styles: { height: '40px' } }],
    };
    const right: Capture = { ...left, variables: { '--plasma-dropdown-item-height': '36px' }, nodes: [{ path: 'div', styles: { height: '36px' } }] };
    const map = new Map([['--plasma-dropdown-item-height', { paramName: 'dropdownItemHeight', id: 'itemHeight' }]]);
    const { diffPng, ...comparison } = compareCaptures(left, right, map, 0.01);
    void diffPng;
    const images = { storybook: 'a.png', builder: 'b.png' };
    const result = overlayResult(comparison, { storybook: false, builder: true }, images);
    assert.equal(result.status, 'diff');
    assert.deepEqual(result.cropped, { builder: true });
    assert.deepEqual(result.images, images);
    assert.equal(result.comparison?.variableDiffs[0]?.property, 'itemHeight');
    const same = overlayResult(compareCaptures(left, left, map, 0.01), { storybook: false, builder: false });
    assert.equal(same.status, 'match');
    assert.equal(same.cropped, undefined);
    assert.equal(same.images, undefined);
});

test('слой: снимок ограничен видимой областью, выход за неё помечается', () => {
    const visible = { x: 100, y: 50, width: 800, height: 600 };
    assert.deepEqual(clipArea({ x: 200, y: 100, width: 300, height: 200 }, visible), {
        clip: { x: 196, y: 96, width: 308, height: 208 },
        cropped: false,
    });
    // Список ниже края фрейма: снимок до края, флаг обрезки.
    assert.deepEqual(clipArea({ x: 200, y: 500, width: 300, height: 400 }, visible), {
        clip: { x: 196, y: 496, width: 308, height: 154 },
        cropped: true,
    });
    // Запас снимка за краем не считается обрезкой.
    assert.equal(clipArea({ x: 102, y: 52, width: 10, height: 10 }, visible)?.cropped, false);
    assert.equal(clipArea({ x: 2000, y: 2000, width: 10, height: 10 }, visible), undefined);
});

test('слой: аргументы открытия закрепляются вместе с args, слои Dropdown, Combobox и Tooltip описаны', () => {
    const dropdown = withDefaults(componentConfigs.Dropdown!, '[data-parity-root]');
    assert.deepEqual(dropdown.args, { alwaysOpened: true });
    assert.ok(dropdown.overlay?.selector);
    const combobox = withDefaults(componentConfigs.Combobox!, '[data-parity-root]');
    assert.deepEqual(combobox.args, { alwaysOpened: true });
    assert.ok(componentConfigs.Tooltip?.overlay?.selector);
    assert.equal(withDefaults(componentConfigs.Button!, '[data-parity-root]').overlay, undefined);
});
