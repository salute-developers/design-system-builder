import { access } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { parseArgs } from 'node:util';

import { COMPONENTS_PACKAGE, readComponentsForGeneration } from './components-input.ts';
import { generateThemes } from './generate-theme.ts';
import { generateComponentsFiles } from './generator/generate.ts';
import {
    CORE_VERSION,
    OUTDATED_PALETTE_SCAFFOLD_HINT,
    cliDirectory,
    findOutdatedPaletteScaffold,
    writePackagePart,
} from './package-output.ts';
import { type PaletteColors, generatePalette, paletteColorsPath, readPaletteColors } from './palette.ts';
import { readThemeSetSource } from './theme-source.ts';
import { resolveLocalThemes } from './local-theme-source.ts';
import { isEntrypoint } from './entrypoint.ts';

/**
 * Генерирует дизайн-систему целиком: тему, компоненты и, если есть `.sdds/palette/colors.json`, палитру одним запуском.
 * Без `--package` в `output` заменяются `src/theme`, `src/components` и `src/palette` (без файла палитры прежний
 * `src/palette` удаляется); с `--package` в `output` пишется
 * папка полного пакета без сборки. К бэкенду CLI не обращается.
 */
export async function main(args: string[] = process.argv.slice(2)) {
    const { values } = parseArgs({
        args,
        options: {
            sdds: { type: 'string', default: join(cliDirectory, '.sdds') },
            components: { type: 'string' },
            web: { type: 'string' },
            tenant: { type: 'string' },
            'default-tenant': { type: 'string' },
            out: { type: 'string', default: join(cliDirectory, 'output') },
            name: { type: 'string' },
            'ds-version': { type: 'string', default: '0.1.0' },
            'core-version': { type: 'string', default: CORE_VERSION },
            package: { type: 'boolean', default: false },
            help: { type: 'boolean', short: 'h' },
        },
    });

    if (values.help) {
        console.log(`Generate a local React design system package (theme, components and palette).

Usage: npm run generate:ds -- [options]
  --sdds <directory>       Local data directory (default: js/cli/.sdds)
  --components <directory> Fetched components (default: <sdds>/components)
  --web <directory>        Directory with web-adapter.json (default: the file bundled in the CLI)
  --tenant <name>          Generate one theme: a tenant name from .sdds/config.json, otherwise
                           a directory name in .sdds/tenants (default: every theme)
  --default-tenant <name>  Theme whose values become the fallbacks in tokens (default: the first
                           generated theme by directory name); looked up like --tenant
  --out <directory>        Output directory (default: js/cli/output)
  --name <name>            Package name; required with --package
  --ds-version <version>   Package version (default: 0.1.0)
  --core-version <version> Plasma core version (default: ${CORE_VERSION})
  --package                Write the whole package (package.json, build configs, src), not built

Typography media queries follow "breakpoints" in .sdds/config.json when it is set: screens from narrow to wide,
e.g. [{"name":"screenS","to":959},{"name":"screenM","from":960,"to":1280},{"name":"screenL","from":1281}]
("from" is min-width, "to" is max-width); only the listed screens are generated. Any number of screens;
a name is camelCase of Latin letters with optional trailing digits (mobile, screenXl, desktop2) and takes
the typography styles tagged with its kebab-case form (screen-s, screen-xl, desktop2).
Combines generate:theme and generate:components: every theme from .sdds/tenants, the components from
the components directory and the bundled web-adapter.json, web token mappings from ${COMPONENTS_PACKAGE}.
The palette (src/palette) comes from <sdds>/palette/colors.json (dsbuilder palette fetch); without the file
it is skipped with a note and an existing src/palette is removed. If the package files in the output directory
were generated without the palette, it is skipped with a warning and src/palette is left as is
(regenerate the whole package with --package; it replaces all of src).
Replaces src/theme, src/components, src/palette and src/index.ts in the output directory; with --package writes
the package files and replaces src. Build it with npm install && npm run build, pack it with npm pack.`);
        return;
    }

    const sddsDirectory = resolve(values.sdds);
    const componentsMeta = await readComponentsForGeneration({
        sddsDirectory,
        components: values.components,
        web: values.web,
    });
    const source = await readThemeSetSource(
        await resolveLocalThemes(sddsDirectory, {
            tenant: values.tenant,
            defaultTenant: values['default-tenant'],
        }),
    );

    const outputDirectory = resolve(values.out);
    const paletteFile = paletteColorsPath(sddsDirectory);
    let colors = await readOptionalPaletteColors(sddsDirectory);
    // Заготовка прежнего генератора не соберёт палитру: тема и компоненты генерируются, `src/palette` не трогается.
    const outdated = colors && !values.package ? await findOutdatedPaletteScaffold(outputDirectory) : null;
    if (!colors) {
        console.log(`Palette skipped: ${paletteFile} not found (run \`dsbuilder palette fetch\` to add it).`);
    } else if (outdated) {
        colors = null;
        console.warn(
            `Warning: palette skipped: ${outdated} was generated without the palette and will not build it. ` +
                OUTDATED_PALETTE_SCAFFOLD_HINT,
        );
    }

    const result = await writePackagePart({
        parts: colors ? ['theme', 'components', 'palette'] : ['theme', 'components'],
        removedParts: colors || outdated ? [] : ['palette'],
        outputDirectory,
        packageName: values.name,
        packageVersion: values['ds-version'],
        coreVersion: values['core-version'],
        pack: values.package,
        fill: async (pathToDir) => {
            await generateThemes(source, join(pathToDir, 'src', 'theme'));
            await generateComponentsFiles({ pathToDir, componentsMeta, hasTheme: true });
            if (colors) await generatePalette(colors, pathToDir);
        },
    });
    console.log(`Generated ${result}`);
}

/**
 * Палитра для `generate:ds`: `null` только если файла нет (ENOENT). Иная ошибка чтения (права, каталог вместо файла)
 * и неверное содержимое пробрасываются до записи в `output`, чтобы прежний `src/palette` не удалился.
 */
async function readOptionalPaletteColors(sddsDirectory: string): Promise<PaletteColors | null> {
    try {
        await access(paletteColorsPath(sddsDirectory));
    } catch (error) {
        if ((error as NodeJS.ErrnoException).code === 'ENOENT') return null;
        throw error;
    }
    return readPaletteColors(sddsDirectory);
}

if (isEntrypoint(import.meta.url)) {
    main().catch((error) => {
        console.error('Failed to generate the design system:', error);
        process.exitCode = 1;
    });
}
