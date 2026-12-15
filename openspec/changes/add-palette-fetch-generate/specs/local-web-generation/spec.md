## ADDED Requirements

### Requirement: Генерация палитры в web-пакет

Web-генератор SHALL предоставлять команду `dsbuilder-web-generator palette` (`npm run generate:palette`), которая
читает `<sdds>/palette/colors.json` и пишет `src/palette/index.ts` с единственным значением `export const palette`
— объектом всех групп из файла с теми же ключами и цветами. Опции `--sdds`, `--out`, `--name`, `--ds-version`,
`--core-version` и `--package` SHALL работать так же, как у `generate:theme`.

#### Scenario: Объект палитры

- **WHEN** `colors.json` равен `{ "neutral": { "red": { "500": "#FF293E" } }, "Avatars": { "red": { "500": "#E31227" } } }`
- **THEN** `src/palette/index.ts` MUST экспортировать `palette`, где `palette.neutral.red[500]` равно `'#FF293E'`, а `palette.Avatars.red[500]` — `'#E31227'`
- **THEN** объект MUST быть объявлен `as const`, чтобы ключи групп, растяжек и ступеней были видны в типах
- **THEN** ключ, не являющийся идентификатором TypeScript, MUST записываться в кавычках

#### Scenario: Нет файла палитры

- **WHEN** `generate:palette` запущен, а `<sdds>/palette/colors.json` отсутствует или не является объектом групп
- **THEN** генератор MUST завершиться ошибкой с путём к файлу до записи в `--out`

#### Scenario: Импорт из пакета

- **WHEN** пакет с палитрой собран `npm install && npm run build`
- **THEN** потребитель MUST иметь возможность выполнить `import { palette } from '<пакет>/palette'`
- **THEN** `import { palette } from '<пакет>'` MUST возвращать объект с теми же группами, растяжками и цветами; в CommonJS это MUST быть тот же экземпляр
- **THEN** путь `'<пакет>/palette'` MUST разрешаться так же, как существующий `'<пакет>/theme'`: в CommonJS и бандлерах без поля `exports` в `package.json`
- **THEN** сборка MUST выпускать `palette/index.js`, `es/palette/index.js` и `palette/index.d.ts`, а корневые `index.js` и `es/index.js` MUST экспортировать `palette`: сборочный индекс (`src-css`) MUST включать палитру, а не только тему и компоненты

#### Scenario: Пересборка без палитры

- **WHEN** пакет был собран с палитрой, затем `src/palette` удалён и пакет собран снова
- **THEN** очистка перед сборкой MUST удалить прежний каталог `palette`, и в собранном пакете MUST NOT остаться файлов палитры

## MODIFIED Requirements

### Requirement: Local web generation output

`npm run generate:theme`, `npm run generate:components` and `npm run generate:palette` SHALL generate the theme, the
components and the palette separately. Each command SHALL replace only its own part of the output directory
(`--out`, default `js/cli/output`).

#### Scenario: Исходники части

- **WHEN** developer runs `generate:theme`, `generate:components` or `generate:palette` without `--package`
- **THEN** CLI MUST replace only `src/theme`, `src/components` or `src/palette` respectively and keep the other parts
- **THEN** `src/index.ts` MUST export exactly what `src` contains: top-level components, the theme and the palette, if present

#### Scenario: Пакет части с --package

- **WHEN** developer runs either command with `--package`
- **THEN** CLI MUST write the whole package of that part to the output directory without building or packing it: `package.json`, the build configuration files, `scripts` and `src`
- **THEN** CLI MUST replace `src` entirely and MUST keep other existing content of the output directory, such as `node_modules`
- **THEN** CLI MUST NOT write a `.tgz` archive
- **THEN** the package name MUST be given by `--name`; without `--name` CLI MUST fail before generating anything
- **WHEN** a command runs without `--package`
- **THEN** `--name` MUST NOT be required, because the package name does not affect `src`
- **THEN** the temporary directory MUST be removed, also when generation fails

#### Scenario: Пакет без темы

- **WHEN** the package has no theme
- **THEN** the package build MUST skip copying theme CSS and MUST NOT export the theme

#### Scenario: Пакет без компонентов

- **WHEN** a package without components (`generate:theme --package` or `generate:palette --package`) is built from a terminal, for example with `npm pack`
- **THEN** `scripts/copy-linaria-components.sh` MUST finish without reading stdin and with exit code 0
- **THEN** it MUST NOT search `src/components` when the directory is missing

#### Scenario: Пакет без палитры

- **WHEN** the package has no `src/palette`
- **THEN** the package MUST NOT export `palette`
- **THEN** `files` of `package.json` MUST list `palette` anyway, as it lists `theme`: npm skips missing paths, and a palette added later without `--package` MUST get into the packed archive

#### Scenario: Палитра добавлена в готовый пакет

- **WHEN** developer runs `generate:ds --package` without the palette file and then `generate:palette` without `--package` into the same output directory
- **THEN** after `npm run build && npm pack` the archive MUST contain `palette/` and `es/palette/`, and importing the package root MUST NOT fail

#### Scenario: Пакет от прежней версии генератора

- **WHEN** a command adds the palette without `--package` and the output directory has an outdated package scaffold: `package.json` has a `files` array without `palette`, or `scripts/copy-linaria-components.sh` exists and does not contain `src/palette`
- **THEN** `generate:palette` MUST fail before changing the output directory with an error that names the outdated file, and `src` MUST stay unchanged
- **THEN** the error and the `generate:ds` warning MUST suggest regenerating the whole package with `ds --package` and MUST say that it replaces `package.json`, the build scripts and all of `src`; they MUST say that `palette --package` replaces `src` with the palette only and fits only a palette-only package, so that following the hint does not drop the theme and the components
- **THEN** `generate:ds` MUST generate the theme and the components, skip the palette with a warning that names the outdated file, and MUST NOT add or remove `src/palette`
- **WHEN** the output directory has no `package.json`, or `package.json` has no `files` field, or the script is missing
- **THEN** CLI MUST write the palette without this check: there is nothing outdated to break the build

### Requirement: Local web design system generation

`npm run generate:ds` SHALL generate the theme, the components and, when `<sdds>/palette/colors.json` exists, the
palette in one run, combining `generate:theme`, `generate:components` and `generate:palette`.

#### Scenario: Исходники дизайн-системы

- **WHEN** developer runs `generate:ds` without `--package`
- **THEN** CLI MUST replace `src/theme`, `src/components`, `src/palette` when the palette file exists, and `src/index.ts` in the output directory
- **THEN** the result MUST be identical to running `generate:theme`, `generate:components` and, when the palette file exists, `generate:palette`

#### Scenario: Полный пакет с --package

- **WHEN** developer runs `generate:ds --package`
- **THEN** CLI MUST write one package directory with the theme, the components and the palette, if present, the same way as a part package

#### Scenario: ДС без загруженной палитры

- **WHEN** developer runs `generate:ds` and `<sdds>/palette/colors.json` is missing
- **THEN** CLI MUST generate the theme and the components without the palette and MUST print a note that the palette was skipped
- **THEN** an existing `src/palette` in the output directory MUST be removed so that the result matches the local data
- **WHEN** the palette file exists but cannot be read, for example because of permissions
- **THEN** CLI MUST fail with that error and MUST NOT remove `src/palette` from the output directory
