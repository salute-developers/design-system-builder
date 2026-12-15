import { readFile } from 'node:fs/promises';
import path from 'node:path';
import pixelmatch from 'pixelmatch';
import { PNG } from 'pngjs';

/** Вычисленные стили узла компонента; путь — цепочка (тег, роль, номер среди соседей того же тега). */
export type StyledNode = Readonly<{ path: string; styles: Readonly<Record<string, string>> }>;

/** Захват точки на одной стороне. */
export type Capture = Readonly<{
    png: Buffer;
    /** CSS-переменные ядра компонента на корне, нормализованные к вычисленным значениям. */
    variables: Readonly<Record<string, string>>;
    nodes: readonly StyledNode[];
    aria?: string;
}>;

/** Переменная ядра → параметр меты (`paramName`) и свойство билдера (`id`). */
export type VariableMap = ReadonlyMap<string, Readonly<{ paramName: string; id: string }>>;

export type VariableDiff = Readonly<{
    name: string;
    storybook: string;
    builder: string;
    paramName?: string;
    property?: string;
    /** Значения совпадают с расхождением переменной темы. */
    theme?: boolean;
    /** Переменная объявлена только на одной стороне: статус точки не решает, вид проверяют стили и пиксели. */
    oneSided?: boolean;
}>;

export type StyleDiff = Readonly<{
    path: string;
    property: string;
    storybook: string;
    builder: string;
    /** Расхождение объясняется расхождением переменной темы с теми же значениями. */
    theme?: boolean;
}>;

/** Результат сравнения точки. */
export type PointComparison = Readonly<{
    /** `theme` — все расхождения объясняются темой дизайн-системы. */
    status: 'match' | 'diff' | 'theme' | 'theme-pixels';
    variableDiffs: readonly VariableDiff[];
    styleDiffs: readonly StyleDiff[];
    missingNodes: readonly Readonly<{ side: 'storybook' | 'builder'; path: string }>[];
    pixelRatio: number;
    size: Readonly<{ storybook: string; builder: string }>;
    diffPng?: Buffer;
}>;

/** CSS-свойства, которые сравниваются у каждого узла. */
export const COMPARED_PROPERTIES: readonly string[] = [
    'display',
    'width',
    'height',
    'min-height',
    'padding-top',
    'padding-right',
    'padding-bottom',
    'padding-left',
    'margin-top',
    'margin-right',
    'margin-bottom',
    'margin-left',
    'gap',
    'color',
    'background-color',
    'background-image',
    'border-top-width',
    'border-top-color',
    'border-top-style',
    'border-top-left-radius',
    'border-top-right-radius',
    'border-bottom-left-radius',
    'border-bottom-right-radius',
    'box-shadow',
    'outline-color',
    'outline-width',
    'outline-style',
    'opacity',
    'font-family',
    'font-size',
    'font-weight',
    'font-style',
    'line-height',
    'letter-spacing',
    'text-transform',
];

/** Первое семейство шрифта: запасные семейства (`Helvetica, Arial`) на вид при загруженном шрифте не влияют. */
export function firstFontFamily(value: string): string {
    return (value.split(',')[0] ?? '').trim().replace(/^['"]|['"]$/g, '');
}

const sameValue = (property: string, left: string, right: string) =>
    left === right || (property.includes('font-family') && firstFontFamily(left) === firstFontFamily(right));

/** Пары значений «Storybook | билдер» расхождений переменных темы. */
export type ThemePairs = ReadonlySet<string>;

export const themePair = (storybook: string, builder: string) => `${storybook}|${builder}`;

function decode(buffer: Buffer): PNG {
    return PNG.sync.read(buffer);
}

/** Переносит изображение на холст нужного размера; пустое место прозрачно. */
function padTo(image: PNG, width: number, height: number): Buffer {
    if (image.width === width && image.height === height) return image.data;
    const out = Buffer.alloc(width * height * 4);
    for (let y = 0; y < image.height; y += 1) {
        image.data.copy(out, y * width * 4, y * image.width * 4, (y + 1) * image.width * 4);
    }
    return out;
}

/** Попиксельное сравнение снимков: доля разных пикселей и карта разницы. */
export function comparePixels(storybookPng: Buffer, builderPng: Buffer) {
    const left = decode(storybookPng);
    const right = decode(builderPng);
    const width = Math.max(left.width, right.width);
    const height = Math.max(left.height, right.height);
    const diff = new PNG({ width, height });
    const changed = pixelmatch(padTo(left, width, height), padTo(right, width, height), diff.data, width, height, {
        threshold: 0.1,
    });
    return {
        ratio: width * height ? changed / (width * height) : 0,
        diffPng: PNG.sync.write(diff),
        size: { storybook: `${left.width}×${left.height}`, builder: `${right.width}×${right.height}` },
    };
}

/** Сравнивает захваты точки; статус `diff` — есть расхождение переменных, стилей, узлов или пикселей выше порога. */
export function compareCaptures(
    storybook: Capture,
    builder: Capture,
    variableMap: VariableMap,
    pixelThreshold: number,
    themePairs: ThemePairs = new Set(),
): PointComparison {
    const variableDiffs: VariableDiff[] = [];
    const names = new Set([...Object.keys(storybook.variables), ...Object.keys(builder.variables)]);
    for (const name of [...names].sort()) {
        const left = storybook.variables[name] ?? '';
        const right = builder.variables[name] ?? '';
        if (sameValue(name, left, right)) continue;
        const param = variableMap.get(name);
        variableDiffs.push({
            name,
            storybook: left || '—',
            builder: right || '—',
            ...(param ? { paramName: param.paramName, property: param.id } : {}),
            ...(!left || !right ? { oneSided: true } : {}),
            ...(themePairs.has(themePair(left, right)) ? { theme: true } : {}),
        });
    }

    const builderNodes = new Map(builder.nodes.map((node) => [node.path, node]));
    const storybookPaths = new Set(storybook.nodes.map((node) => node.path));
    const styleDiffs: StyleDiff[] = [];
    const missingNodes: PointComparison['missingNodes'][number][] = [];
    for (const node of storybook.nodes) {
        const other = builderNodes.get(node.path);
        if (!other) {
            missingNodes.push({ side: 'builder', path: node.path });
            continue;
        }
        for (const property of COMPARED_PROPERTIES) {
            const left = node.styles[property] ?? '';
            const right = other.styles[property] ?? '';
            if (sameValue(property, left, right)) continue;
            styleDiffs.push({
                path: node.path,
                property,
                storybook: left,
                builder: right,
                ...(themePairs.has(themePair(left, right)) ? { theme: true } : {}),
            });
        }
    }
    for (const node of builder.nodes) {
        if (!storybookPaths.has(node.path)) missingNodes.push({ side: 'storybook', path: node.path });
    }

    const pixels = comparePixels(storybook.png, builder.png);
    const own = variableDiffs.some((diff) => !diff.theme && !diff.oneSided) || styleDiffs.some((diff) => !diff.theme);
    const themed = variableDiffs.some((diff) => diff.theme) || styleDiffs.some((diff) => diff.theme);
    const pixelsDiffer = pixels.ratio > pixelThreshold;
    // «Только из-за темы» — без собственных расхождений и при совпадающих снимках. Разницу пикселей тема не объясняет
    // сама по себе (форма SVG видна только по пикселям): при расхождениях темы это отдельный статус для ручной проверки.
    const status: PointComparison['status'] =
        own || missingNodes.length > 0 || (pixelsDiffer && !themed)
            ? 'diff'
            : themed
              ? pixelsDiffer
                  ? 'theme-pixels'
                  : 'theme'
              : 'match';
    const differs = status !== 'match' || pixelsDiffer;
    return {
        status,
        variableDiffs,
        styleDiffs,
        missingNodes,
        pixelRatio: pixels.ratio,
        size: pixels.size,
        ...(differs ? { diffPng: pixels.diffPng } : {}),
    };
}

/** Строит из словаря токенов ядра (`export const tokens = { key: '--var' }`) пары «ключ → переменная». */
export function parseTokens(source: string): Map<string, string> {
    const block = /export const tokens\s*=\s*{([\s\S]*?)\n};/.exec(source)?.[1] ?? '';
    const pairs = new Map<string, string>();
    for (const match of block.matchAll(/(\w+)\s*:\s*['"`](--[\w-]+)['"`]/g)) {
        const [, key, variable] = match;
        if (key && variable) pairs.set(key, variable);
    }
    return pairs;
}

/** Параметр меты web: `paramName` — ключ токена ядра, `id` — свойство билдера. */
export type ApiMetaParam = Readonly<{ paramName: string; id: string; type?: string; state?: string }>;

/**
 * Карта «переменная → `paramName` → `id`» компонента: токены из исходников ядра plasma, параметры из меты плагина.
 * Без исходников plasma карта пустая.
 */
export async function loadVariableMap(
    plasmaDir: string | undefined,
    component: string,
    params: readonly ApiMetaParam[],
): Promise<VariableMap> {
    const map = new Map<string, { paramName: string; id: string }>();
    if (!plasmaDir) return map;
    const file = path.join(plasmaDir, 'packages/plasma-new-hope/src/components', component, `${component}.tokens.ts`);
    let source: string;
    try {
        source = await readFile(file, 'utf8');
    } catch {
        return map;
    }
    const byParamName = new Map(params.map((param) => [param.paramName, param]));
    for (const [key, variable] of parseTokens(source)) {
        const param = byParamName.get(key);
        if (param) map.set(variable, { paramName: param.paramName, id: param.id });
    }
    return map;
}
