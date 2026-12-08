import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, describe, it } from 'node:test';

const cliDir = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const tsx = join(cliDir, 'node_modules', '.bin', 'tsx');

/** Минимальный клон plasma: токены ядра и конфиг sdds-serv одного компонента. */
const writePlasma = (root: string) => {
    const core = join(root, 'packages/plasma-new-hope/src/components/Chip');
    const serv = join(root, 'packages/sdds-serv/src/components/Chip');
    mkdirSync(core, { recursive: true });
    mkdirSync(serv, { recursive: true });
    writeFileSync(
        join(core, 'Chip.tokens.ts'),
        `export const tokens = {
    background: '--plasma-chip-background',
    color: '--plasma-chip-color',
    height: '--plasma-chip-height',
    padding: '--plasma-chip-padding',
    borderRadius: '--plasma-chip-border-radius',
    fontFamily: '--plasma-chip-font-family',
    fontSize: '--plasma-chip-font-size',
    fontStyle: '--plasma-chip-font-style',
    fontWeight: '--plasma-chip-font-weight',
    letterSpacing: '--plasma-chip-letter-spacing',
    lineHeight: '--plasma-chip-line-height',
    disabledOpacity: '--plasma-chip-disabled-opacity',
};
`,
    );
    writeFileSync(join(core, 'Chip.tsx'), `export const chipRoot = { defaults: { view: 'default', size: 'm' } };\n`);
    writeFileSync(
        join(serv, 'Chip.config.ts'),
        `export const config = {
    defaults: {
        view: 'default',
        size: 'm',
    },
    variations: {
        view: {
            default: css\`
                \${tokens.background}: \${surfaceTransparentSecondary};
                \${tokens.color}: \${textPrimary};
            \`,
            accent: css\`
                \${tokens.background}: \${surfaceAccent};
                \${tokens.color}: \${textPrimary};
            \`,
        },
        size: {
            m: css\`
                \${tokens.height}: 2rem;
                \${tokens.padding}: 0.25rem 0.5rem;
                \${tokens.borderRadius}: 0.75rem;
                \${tokens.fontFamily}: \${bodyM.fontFamily};
                \${tokens.fontSize}: \${bodyM.fontSize};
                \${tokens.fontStyle}: \${bodyM.fontStyle};
                \${tokens.fontWeight}: \${bodyM.fontWeight};
                \${tokens.letterSpacing}: \${bodyM.letterSpacing};
                \${tokens.lineHeight}: \${bodyM.lineHeight};
            \`,
            l: css\`
                \${tokens.height}: 3rem;
                \${tokens.padding}: 0.25rem 1rem;
                \${tokens.borderRadius}: 1rem;
            \`,
        },
        disabled: {
            true: css\`
                \${tokens.disabledOpacity}: 0.4;
            \`,
        },
    },
};
`,
    );
    writeFileSync(join(serv, 'Chip.tsx'), `/** Чип. */\nexport const Chip = component(mergeConfig(chipConfig, config));\n`);
};

/** Локальная тема после `theme fetch`: имена токенов и web-значения формы. */
const writeTheme = (sdds: string, name = 'base_default') => {
    const theme = join(sdds, 'tenants', name);
    mkdirSync(join(theme, 'web'), { recursive: true });
    const token = (tokenName: string, type: string) => ({ name: tokenName, type });
    writeFileSync(
        join(theme, 'meta.json'),
        JSON.stringify({
            name,
            version: '0.1.0',
            tokens: [
                token('light.surface.default.transparent-secondary', 'color'),
                token('dark.surface.default.transparent-secondary', 'color'),
                token('light.surface.default.accent', 'color'),
                token('light.text.default.primary', 'color'),
                token('screen-s.body.m.normal', 'typography'),
                token('round.m', 'shape'),
                token('round.l', 'shape'),
            ],
        }),
    );
    writeFileSync(join(theme, 'web', 'web_shape.json'), JSON.stringify({ 'round.m': '0.75rem', 'round.l': '1rem' }));
};

const run = (sdds: string, plasma: string, ...args: string[]) =>
    spawnSync(tsx, [join(cliDir, 'local', 'import-plasma-component.ts'), '--component=Chip', `--plasma=${plasma}`, `--sdds=${sdds}`, ...args], {
        encoding: 'utf8',
        env: { ...process.env, PLASMA_DIR: plasma },
    });

describe('import:plasma', () => {
    let root = '';
    let plasma = '';
    let sdds = '';
    beforeEach(() => {
        root = mkdtempSync(join(tmpdir(), 'dsb-import-'));
        plasma = join(root, 'plasma');
        sdds = join(root, '.sdds');
        writePlasma(plasma);
        writeTheme(sdds);
    });
    afterEach(() => rmSync(root, { recursive: true, force: true }));

    it('dry run reports and writes nothing', () => {
        const result = run(sdds, plasma);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        assert.match(result.stdout, /Dry run/);
        assert.match(result.stdout, /Would write: .*chip_default_config\.json/);
        assert.equal(existsSync(join(sdds, 'components', 'meta.json')), false);
    });

    it('resolves a same-style property reference to the theme token of the final assignment', () => {
        const file = join(plasma, 'packages/sdds-serv/src/components/Chip/Chip.config.ts');
        const src = readFileSync(file, 'utf8').replaceAll(
            '${tokens.color}: ${textPrimary};',
            '${tokens.color}: var(${tokens.background});',
        );
        writeFileSync(file, src);
        const result = run(sdds, plasma, '--apply', `--templates=${join(root, 'templates')}`);
        assert.equal(result.status, 0, result.stderr);
        const config = JSON.parse(readFileSync(join(sdds, 'components/chip_default_config.json'), 'utf8'));
        const views = config.variations.filter((v: { id: string }) => ['default', 'accent'].includes(v.id));
        assert.equal(views.length, 2);
        for (const view of views) assert.deepEqual(view.props.color, view.props.background);
        assert.notEqual(views[0].props.color.default, views[1].props.color.default);
    });

    it('печатает шаблоны по значению вариации, когда константы шаблона различаются по размерам', () => {
        const config = join(plasma, 'packages/sdds-serv/src/components/Chip/Chip.config.ts');
        writeFileSync(config, readFileSync(config, 'utf8').replace('padding}: 0.25rem 1rem;', 'padding}: 0.375rem 1rem;'));
        const result = run(sdds, plasma);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        assert.match(result.stdout, /"padding": "0\.25rem \$1"/);
        assert.match(result.stdout, /"variationTemplates": \{\s+"size": \{\s+"l": \{\s+"padding": \{\s+"padding": "0\.375rem \$1"/);
        assert.doesNotMatch(result.stdout, /второе число взято из него/);
    });

    it('не заводит шаблоны по значению, если свойство задаётся ещё в другой вариации', () => {
        const config = join(plasma, 'packages/sdds-serv/src/components/Chip/Chip.config.ts');
        writeFileSync(
            config,
            readFileSync(config, 'utf8')
                .replace('padding}: 0.25rem 1rem;', 'padding}: 0.375rem 1rem;')
                .replace('\${tokens.background}: \${surfaceAccent};', '\${tokens.background}: \${surfaceAccent};\n                \${tokens.padding}: 0.25rem 0.75rem;'),
        );
        const result = run(sdds, plasma);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        assert.doesNotMatch(result.stdout, /"variationTemplates"/);
        assert.match(result.stdout, /padding: задаётся ещё в/);
    });

    it('writes the package config by the model rules and prints templates for web-adapter.json', () => {
        // Манифест генератора уходит во временную папку, настоящие шаблоны не трогаются.
        const templates = join(root, 'templates');
        const manifestDir = join(templates, 'Chip');
        const result = run(sdds, plasma, '--apply', `--templates=${templates}`);
        {
            assert.equal(result.status, 0, result.stdout + result.stderr);
            const meta = JSON.parse(readFileSync(join(sdds, 'components', 'meta.json'), 'utf8'));
            assert.deepEqual(meta.components, [{ componentName: 'chip', styleName: 'default', config: 'chip_default_config.json' }]);
            const config = JSON.parse(readFileSync(join(sdds, 'components', 'chip_default_config.json'), 'utf8'));
            // disabled — инвариант, а не вариация.
            assert.deepEqual(config.props, { disabledOpacity: { type: 'float', value: 0.4 } });
            assert.deepEqual(config.bindings, [
                { name: 'view', type: 'enum', values: ['default', 'accent'], defaultValue: 'default' },
                { name: 'size', type: 'enum', values: ['m', 'l'], defaultValue: 'm' },
            ]);
            const byId = Object.fromEntries(config.variations.map((v: { id: string; props: unknown }) => [v.id, v.props]));
            // Цвет по токену темы — в `default`; шрифтовая группа — одно свойство typography;
            // радиус совпал с токенами формы — shape; многозначный отступ — число стиля, шаблон в отчёте.
            assert.deepEqual(byId.default, {
                background: { type: 'color', default: 'surface.default.transparent-secondary' },
                color: { type: 'color', default: 'text.default.primary' },
            });
            assert.deepEqual(byId.m, {
                height: { type: 'dimension', value: 32 },
                padding: { type: 'dimension', value: 8 },
                borderRadius: { type: 'shape', value: 'round.m' },
                textStyle: { type: 'typography', value: 'body.m.normal' },
            });
            assert.deepEqual(byId.l.borderRadius, { type: 'shape', value: 'round.l' });
            assert.equal(JSON.stringify(config).includes('0.25rem $1'), false);
            // Шаблон печатается фрагментом записи web-adapter.json и не попадает в манифест генератора.
            const manifestFile = join(manifestDir, 'component.json');
            assert.equal(existsSync(manifestFile) && readFileSync(manifestFile, 'utf8').includes('0.25rem $1'), false);
            assert.match(result.stdout, /"componentName": "chip"/);
            assert.match(result.stdout, /"padding": "0\.25rem \$1"/);
            // Повторный импорт без --remove перезаписывает записи компонента.
            const again = run(sdds, plasma, '--apply', `--templates=${templates}`);
            assert.equal(again.status, 0, again.stdout + again.stderr);
            assert.equal(JSON.parse(readFileSync(join(sdds, 'components', 'meta.json'), 'utf8')).components.length, 1);
            const removed = run(sdds, plasma, '--remove', '--apply');
            assert.equal(removed.status, 0, removed.stdout + removed.stderr);
            assert.equal(JSON.parse(readFileSync(join(sdds, 'components', 'meta.json'), 'utf8')).components.length, 0);
            assert.equal(existsSync(join(sdds, 'components', 'chip_default_config.json')), false);
        }
    });

    it('preserves numeric units for value annotations before classifying dimensions and radii', () => {
        mkdirSync(join(sdds, 'web'), { recursive: true });
        writeFileSync(
            join(sdds, 'web', 'web-api-meta.json'),
            JSON.stringify([
                { componentName: 'Chip', params: [
                    { paramName: 'height', type: 'value', id: 'height' },
                    { paramName: 'borderRadius', type: 'value', id: 'borderRadius' },
                ] },
            ]),
        );
        const result = run(sdds, plasma, '--apply', `--templates=${join(root, 'templates')}`);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        const config = JSON.parse(readFileSync(join(sdds, 'components', 'chip_default_config.json'), 'utf8'));
        const byId = Object.fromEntries(config.variations.map((v: { id: string; props: unknown }) => [v.id, v.props]));
        assert.deepEqual(byId.m.height, { type: 'value', value: '2rem' });
        assert.deepEqual(byId.l.height, { type: 'value', value: '3rem' });
        assert.deepEqual(byId.m.borderRadius, { type: 'value', value: '0.75rem' });
        assert.deepEqual(byId.l.borderRadius, { type: 'value', value: '1rem' });
    });

    it('reports type mismatches with the web api meta and takes a shape token from --shape', () => {
        // Глобальный слой считает padding значением целиком, а borderRadius — формой с другими числами.
        mkdirSync(join(sdds, 'web'), { recursive: true });
        writeFileSync(
            join(sdds, 'web', 'web-api-meta.json'),
            JSON.stringify([
                { componentName: 'Chip', params: [{ paramName: 'padding', type: 'value', id: 'padding' }, { paramName: 'borderRadius', type: 'shape', id: 'borderRadius' }] },
            ]),
        );
        const result = run(sdds, plasma);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        assert.match(result.stdout, /ТРЕБУЕТ РЕШЕНИЯ[\s\S]*padding: тип dimension расходится с глобальным слоем \(padding: value\)/);
        assert.doesNotMatch(result.stdout, /borderRadius: тип/);

        // Радиус, не совпавший ни с одним round.*, с --shape остаётся формой с указанным токеном.
        const plasmaConfig = join(plasma, 'packages', 'sdds-serv', 'src', 'components', 'Chip', 'Chip.config.ts');
        writeFileSync(plasmaConfig, readFileSync(plasmaConfig, 'utf8').replace('0.75rem', '0.0625rem'));
        const plain = run(sdds, plasma);
        assert.match(plain.stdout, /borderRadius: 0.0625rem не совпадают ни с одним round\.\*/);
        assert.match(plain.stdout, /borderRadius: тип dimension расходится с глобальным слоем \(borderRadius: shape\); .*--shape=borderRadius=/);
        const forced = run(sdds, plasma, '--shape=borderRadius=round.l');
        assert.equal(forced.status, 0, forced.stdout + forced.stderr);
        assert.match(forced.stdout, /borderRadius: 0.0625rem заменены токеном round.l по --shape/);
        assert.doesNotMatch(forced.stdout, /borderRadius: тип/);
        const unknown = run(sdds, plasma, '--shape=borderRadius=round.nope');
        assert.notEqual(unknown.status, 0);
        assert.match(unknown.stdout + unknown.stderr, /round.nope/);
    });

    it('stops when a variation conflicts with a core prop of the web api meta', () => {
        // Проп ядра size — перечисление без стиля l: вариация отдала бы ядру значение вне списка.
        mkdirSync(join(sdds, 'web'), { recursive: true });
        writeFileSync(
            join(sdds, 'web', 'web-api-meta.json'),
            JSON.stringify([
                {
                    componentName: 'Chip',
                    params: [],
                    coreProps: [
                        { name: 'size', kind: 'literals', values: ['m'] },
                        { name: 'view', kind: 'string' },
                    ],
                },
            ]),
        );
        const templates = join(root, 'templates');
        const result = run(sdds, plasma, '--apply', `--templates=${templates}`);
        assert.notEqual(result.status, 0);
        assert.match(result.stdout + result.stderr, /Component Chip: variation "size" conflicts with core prop "size": styles l/);
        assert.equal(existsSync(join(sdds, 'components', 'meta.json')), false);
        assert.equal(existsSync(join(templates, 'Chip', 'component.json')), false);
    });

    it('takes a fallback token from var() and a single typography part by the web api meta', () => {
        // Как у Skeleton: цвет через переменную темы plasma с запасным токеном, высоты — части типографики.
        const config = join(plasma, 'packages', 'sdds-serv', 'src', 'components', 'Chip', 'Chip.config.ts');
        writeFileSync(
            config,
            readFileSync(config, 'utf8')
                .replace('${surfaceTransparentSecondary};', 'var(--plasma-colors-chip-background, ${surfaceTransparentSecondary});')
                .replaceAll('${textPrimary};', 'var(--plasma-colors-chip-color, ${textUnknown});')
                .replace(/\s*\$\{tokens\.(fontFamily|fontStyle|fontWeight|letterSpacing)\}: \$\{bodyM\.\w+\};/g, ''),
        );
        const theme = join(sdds, 'tenants', 'base_default', 'web');
        writeFileSync(join(theme, 'web_typography.json'), JSON.stringify({ 'screen-s.body.m.normal': { fontSize: '0.875rem', lineHeight: '1.25rem' } }));
        mkdirSync(join(sdds, 'web'), { recursive: true });
        const meta = (lineHeight: Record<string, string>) =>
            writeFileSync(
                join(sdds, 'web', 'web-api-meta.json'),
                JSON.stringify([
                    {
                        componentName: 'Chip',
                        params: [
                            { paramName: 'background', type: 'color', id: 'background' },
                            { paramName: 'fontSize', type: 'dimension', id: 'fontSize' },
                            { paramName: 'lineHeight', id: 'lineHeight', ...lineHeight },
                        ],
                    },
                ]),
            );
        meta({ type: 'typography', part: 'lineHeight' });
        const result = run(sdds, plasma, '--apply', `--templates=${join(root, 'templates')}`);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        const package_ = JSON.parse(readFileSync(join(sdds, 'components', 'chip_default_config.json'), 'utf8'));
        const byId = Object.fromEntries(package_.variations.map((v: { id: string; props: unknown }) => [v.id, v.props]));
        assert.deepEqual(byId.default.background, { type: 'color', default: 'surface.default.transparent-secondary' });
        assert.deepEqual(byId.m.lineHeight, { type: 'typography', value: 'body.m.normal' });
        assert.deepEqual(byId.m.fontSize, { type: 'dimension', value: 14 });
        assert.match(result.stdout, /переменная --plasma-colors-chip-background в сид не переносится/);
        assert.match(result.stdout, /ПРИБЛИЖЕНИЯ[\s\S]*size\.m\.fontSize: bodyM\.fontSize взят числом 14px экрана screen-s/);
        // Несопоставленный запасной идентификатор остаётся строкой, как раньше.
        assert.equal(byId.default.color.type, 'value');
        assert.match(result.stdout, /textUnknown/);

        // Без аннотации отдельного свойства одиночная часть — по-прежнему неполная шрифтовая группа.
        meta({ type: 'typography', part: 'fontSize' });
        const unannotated = run(sdds, plasma);
        assert.equal(unannotated.status, 0, unannotated.stdout + unannotated.stderr);
        assert.match(unannotated.stdout, /ТРЕБУЕТ РЕШЕНИЯ[\s\S]*size\.m\.textStyle: шрифтовая группа неполная или смешанная \(LineHeight=bodyM\)/);
    });

    it('names typography theme variables like the theme generator: h3-bold, dspl-l', () => {
        const core = join(plasma, 'packages/plasma-new-hope/src/components/Chip/Chip.tokens.ts');
        writeFileSync(core, readFileSync(core, 'utf8').replace('};', "    typoMix: '--plasma-chip-typo-mix',\n};"));
        const serv = join(plasma, 'packages/sdds-serv/src/components/Chip/Chip.config.ts');
        writeFileSync(
            serv,
            readFileSync(serv, 'utf8').replace(
                '${tokens.height}: 3rem;',
                '${tokens.height}: 3rem;\n                ${tokens.typoMix}: max(${h3Bold.fontWeight}, ${dsplL.lineHeight});',
            ),
        );
        const meta = join(sdds, 'tenants', 'base_default', 'meta.json');
        const theme = JSON.parse(readFileSync(meta, 'utf8'));
        theme.tokens.push(
            { name: 'screen-s.header.h3.bold', type: 'typography' },
            { name: 'screen-s.display.l.normal', type: 'typography' },
        );
        writeFileSync(meta, JSON.stringify(theme));

        const result = run(sdds, plasma, '--apply', `--templates=${join(root, 'templates')}`);
        assert.equal(result.status, 0, result.stdout + result.stderr);
        const config = JSON.parse(readFileSync(join(sdds, 'components', 'chip_default_config.json'), 'utf8'));
        const l = config.variations.find((variation: { id: string }) => variation.id === 'l').props;
        assert.deepEqual(l.typoMix, {
            type: 'value',
            value: 'max(var(--plasma-typo-h3-bold-font-weight), var(--plasma-typo-dspl-l-line-height))',
        });
    });

    it('stops without a local theme and names theme fetch', () => {
        rmSync(join(sdds, 'tenants'), { recursive: true, force: true });
        const result = run(sdds, plasma);
        assert.notEqual(result.status, 0);
        assert.match(result.stdout + result.stderr, /dsbuilder theme fetch/);
    });
});
