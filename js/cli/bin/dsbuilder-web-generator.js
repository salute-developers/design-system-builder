#!/usr/bin/env node
// Исполняемый файл npm-пакета web-генератора: `dsbuilder-web-generator <theme|components|palette|ds|docs|api-meta|manifests> [options]`.
// Генератор написан на TypeScript и запускается через загрузчик tsx, как `npm run generate:*` в репозитории.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { register } from 'tsx/esm/api';

// Команды пакетов используют общие пути по умолчанию. Другие команды задают собственные аргументы.
const COMMANDS = {
    theme: { module: '../src/theme.ts', subject: 'theme' },
    components: { module: '../src/components.ts', subject: 'components' },
    palette: { module: '../src/palette.ts', subject: 'the palette' },
    ds: { module: '../src/ds.ts', subject: 'the design system' },
    docs: { module: '../src/react-docs/index.ts', subject: 'the React documentation tree', argsFor: (args) => args },
    'api-meta': { module: '../src/generate-api-meta.ts', subject: 'the web API meta', argsFor: dataCommandArgs },
    manifests: { module: '../src/component-manifests.ts', subject: 'the component manifests', argsFor: dataCommandArgs },
};

const USAGE = `Usage: dsbuilder-web-generator <command> [options]

Commands:
  theme        Generate the theme (src/theme) or a theme-only package with --package
  components   Generate the components (src/components) or a components-only package with --package
  palette      Generate the palette (src/palette) from .sdds/palette/colors.json or a palette-only package
               with --package
  ds           Generate the whole design system or the full package with --package
  docs         Aggregate React documentation into .sdds/temp/docs
  api-meta     Write the web API meta of @salutejs/plasma-new-hope installed in the current directory
               (--out <file> required; --package <name> for another components package)
  manifests    Write the component manifests of the generator as one JSON (--out <file> required)

Run dsbuilder-web-generator <command> --help for the options of a command.
By default the data is read from ./.sdds and the result is written to ./output of the current directory.
NPM_PACKAGE_SCOPE sets the scope of the generated package (default: @sddsjs).`;

/**
 * Умолчания `--sdds` и `--out` в модулях генератора указывают на его собственный каталог (так удобно в
 * репозитории); для установленной команды данные и результат лежат в текущем каталоге.
 */
const withWorkingDirectoryDefaults = (args) => {
    const given = (name) => args.some((arg) => arg === `--${name}` || arg.startsWith(`--${name}=`));
    return [
        ...(given('sdds') ? [] : ['--sdds', join(process.cwd(), '.sdds')]),
        ...(given('out') ? [] : ['--out', join(process.cwd(), 'output')]),
        ...args,
    ];
};

/** `--out` обязателен; у `api-meta` пакет компонентов по умолчанию — ядро plasma. */
function dataCommandArgs(args, command) {
    const given = (name) => args.some((arg) => arg === `--${name}` || arg.startsWith(`--${name}=`));
    if (!given('out') && !given('help') && !args.includes('-h')) {
        throw new Error(`${command}: --out <file> is required.`);
    }
    return command === 'api-meta' && !given('package') && !given('source')
        ? ['--package', '@salutejs/plasma-new-hope', ...args]
        : args;
}

const [command, ...args] = process.argv.slice(2);

if (command === '--version' || command === '-v') {
    const { version } = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8'));
    console.log(version);
} else if (command === '--help' || command === '-h') {
    console.log(USAGE);
} else if (!Object.hasOwn(COMMANDS, command ?? '')) {
    console.error(command ? `Unknown command: ${command}\n\n${USAGE}` : USAGE);
    process.exitCode = 2;
} else {
    const { module, subject, argsFor = withWorkingDirectoryDefaults } = COMMANDS[command];
    register();
    try {
        const { main } = await import(module);
        await main(argsFor(args, command));
    } catch (error) {
        console.error(`Failed to generate ${subject}:`, error);
        process.exitCode = 1;
    }
}
