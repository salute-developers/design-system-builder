import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { parseArgs } from 'node:util';

import {
    CORE_VERSION,
    OUTDATED_PALETTE_SCAFFOLD_HINT,
    cliDirectory,
    findOutdatedPaletteScaffold,
    writePackagePart,
} from './package-output.ts';
import { isEntrypoint } from './entrypoint.ts';

/** Ступень растяжки (`"500"`) → цвет. */
export type PaletteRamp = Record<string, string>;
/** Растяжка (`red`, `h0`) → ступени. */
export type PaletteGroup = Record<string, PaletteRamp>;
/** Группа (`base`, `neutral`, `accent`, пользовательская) → растяжки; содержимое `.sdds/palette/colors.json`. */
export type PaletteColors = Record<string, PaletteGroup>;

/** Файл палитры, который пишет `dsbuilder palette fetch`. */
export const paletteColorsPath = (sddsDirectory: string) => join(sddsDirectory, 'palette', 'colors.json');

/** Ключи, которые в объектном литерале меняют прототип или пересекаются с его свойствами. */
const RESERVED_KEYS = new Set(['__proto__', 'constructor', 'prototype']);

const isPlainObject = (value: unknown): value is Record<string, unknown> =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

/** Проверяет форму `{ <группа>: { <растяжка>: { <ступень>: <цвет> } } }`; ошибка называет файл и место. */
function validatePaletteColors(value: unknown, file: string): PaletteColors {
    const fail = (reason: string): never => {
        throw new Error(`${file} is not a palette: ${reason}. Run \`dsbuilder palette fetch\` to download it again.`);
    };
    const checkKey = (key: string, where: string) => {
        if (RESERVED_KEYS.has(key)) fail(`${where} has the reserved key "${key}"`);
    };
    if (!isPlainObject(value)) return fail('expected an object of palette groups');
    if (Object.keys(value).length === 0) fail('there are no palette groups');
    for (const [group, ramps] of Object.entries(value)) {
        checkKey(group, 'the palette');
        if (!isPlainObject(ramps)) fail(`group "${group}" is not an object of ramps`);
        for (const [shade, steps] of Object.entries(ramps as Record<string, unknown>)) {
            checkKey(shade, `group "${group}"`);
            if (!isPlainObject(steps)) fail(`ramp "${group}.${shade}" is not an object of steps`);
            for (const [step, color] of Object.entries(steps as Record<string, unknown>)) {
                checkKey(step, `ramp "${group}.${shade}"`);
                if (typeof color !== 'string') fail(`color "${group}.${shade}.${step}" is not a string`);
            }
        }
    }
    return value as PaletteColors;
}

/** Читает и проверяет `<sdds>/palette/colors.json`; отсутствующий или неверный файл — ошибка с путём. */
export async function readPaletteColors(sddsDirectory: string): Promise<PaletteColors> {
    const file = paletteColorsPath(sddsDirectory);
    let text: string;
    try {
        text = await readFile(file, 'utf8');
    } catch (error) {
        if ((error as NodeJS.ErrnoException).code === 'ENOENT') {
            throw new Error(`Palette file not found: ${file}. Run \`dsbuilder palette fetch\` first.`);
        }
        throw error;
    }
    let parsed: unknown;
    try {
        parsed = JSON.parse(text);
    } catch (error) {
        throw new Error(`${file} is not valid JSON: ${(error as Error).message}`);
    }
    return validatePaletteColors(parsed, file);
}

const IDENTIFIER = /^[A-Za-z_$][A-Za-z0-9_$]*$/;
/** Каноничное неотрицательное целое: такой ключ можно записать числом, `palette.neutral.red[500]`. */
const ARRAY_INDEX = /^(0|[1-9][0-9]*)$/;

/** Строковый литерал в одинарных кавычках. */
const quote = (value: string) => `'${JSON.stringify(value).slice(1, -1).replace(/\\"/g, '"').replace(/'/g, "\\'")}'`;

/** Ключ объектного литерала: идентификатор и число как есть, иное — в кавычках. */
const literalKey = (key: string) =>
    IDENTIFIER.test(key) || (ARRAY_INDEX.test(key) && Number.isSafeInteger(Number(key))) ? key : quote(key);

const INDENT = '    ';

const objectLiteral = (entries: [string, string][], depth: number) => {
    if (entries.length === 0) return '{}';
    const inner = INDENT.repeat(depth + 1);
    return `{\n${entries.map(([key, value]) => `${inner}${literalKey(key)}: ${value},`).join('\n')}\n${INDENT.repeat(depth)}}`;
};

/** Исходник `src/palette/index.ts`: единственное значение `palette` со всеми группами файла и его тип. */
export function createPaletteSource(colors: PaletteColors): string {
    const body = objectLiteral(
        Object.entries(colors).map(([group, ramps]) => [
            group,
            objectLiteral(
                Object.entries(ramps).map(([shade, steps]) => [
                    shade,
                    objectLiteral(
                        Object.entries(steps).map(([step, color]) => [step, quote(color)]),
                        2,
                    ),
                ]),
                1,
            ),
        ]),
        0,
    );
    return `// Generated by DS Builder, do not change this manually!
export const palette = ${body} as const;

export type Palette = typeof palette;
`;
}

/** Пишет `src/palette/index.ts` в каталог пакета `pathToDir`. */
export async function generatePalette(colors: PaletteColors, pathToDir: string): Promise<void> {
    const directory = join(pathToDir, 'src', 'palette');
    await mkdir(directory, { recursive: true });
    await writeFile(join(directory, 'index.ts'), createPaletteSource(colors));
}

/**
 * Генерирует палитру дизайн-системы из `.sdds/palette/colors.json` в `src/palette`. Без `--package` в `output`
 * заменяется только `src/palette`; с `--package` пишется папка пакета из одной палитры без сборки.
 * К бэкенду CLI не обращается: файл загружает `dsbuilder palette fetch`.
 */
export async function main(args: string[] = process.argv.slice(2)) {
    const { values } = parseArgs({
        args,
        options: {
            sdds: { type: 'string', default: join(cliDirectory, '.sdds') },
            out: { type: 'string', default: join(cliDirectory, 'output') },
            name: { type: 'string' },
            'ds-version': { type: 'string', default: '0.1.0' },
            'core-version': { type: 'string', default: CORE_VERSION },
            package: { type: 'boolean', default: false },
            help: { type: 'boolean', short: 'h' },
        },
    });

    if (values.help) {
        console.log(`Generate the palette of a local React design system package.

Usage: npm run generate:palette -- [options]
  --sdds <directory>       Local data directory (default: js/cli/.sdds)
  --out <directory>        Output directory (default: js/cli/output)
  --name <name>            Package name; required with --package
  --ds-version <version>   Package version (default: 0.1.0)
  --core-version <version> Plasma core version (default: ${CORE_VERSION})
  --package                Write the whole palette-only package (package.json, build configs, src), not built

Reads <sdds>/palette/colors.json written by \`dsbuilder palette fetch\`:
{ "<group>": { "<shade>": { "<step>": "<color>" } } }.
Writes src/palette/index.ts with \`export const palette\` (all groups) and the type Palette; the package
exports it as \`import { palette } from '<package>/palette'\` and from its root.
Replaces only src/palette (and src/index.ts) in the output directory; fails if the package files there
were generated without the palette: regenerate the whole package with \`ds --package\`, since
\`palette --package\` replaces src with the palette only. With --package writes the package files and
replaces src. Build it with npm install && npm run build, pack it with npm pack.`);
        return;
    }

    const colors = await readPaletteColors(resolve(values.sdds));
    const outputDirectory = resolve(values.out);
    // Заготовка прежнего генератора соберёт `palette/index.d.ts` без `palette/index.js`: отказ до изменений в `output`.
    const outdated = values.package ? null : await findOutdatedPaletteScaffold(outputDirectory);
    if (outdated) {
        throw new Error(
            `${outdated} was generated without the palette and will not build it. ${OUTDATED_PALETTE_SCAFFOLD_HINT}`,
        );
    }

    const result = await writePackagePart({
        parts: ['palette'],
        outputDirectory,
        packageName: values.name,
        packageVersion: values['ds-version'],
        coreVersion: values['core-version'],
        pack: values.package,
        fill: (pathToDir) => generatePalette(colors, pathToDir),
    });
    console.log(`Generated ${result}`);
}

if (isEntrypoint(import.meta.url)) {
    main().catch((error) => {
        console.error('Failed to generate palette:', error);
        process.exitCode = 1;
    });
}
