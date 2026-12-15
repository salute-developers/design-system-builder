## MODIFIED Requirements

### Requirement: Web toolchain delegate

CLI SHALL register a platform delegate with toolchain id `web` that serves the `react` target platform through
the web generator: the npm scripts of `js/cli` when a generator directory is given explicitly, otherwise the
installed `dsbuilder-web-generator`: the managed installation or the one from global npm.

#### Scenario: Делегат объявляет себя

- **WHEN** CLI builds its platform delegate registry
- **THEN** the registry MUST resolve `react` to the `web` toolchain
- **THEN** the `web` toolchain MUST declare the capabilities `THEME`, `COMPONENTS`, `DESIGN_SYSTEM` and `DOCS_AGGREGATE`

#### Scenario: Агрегация React-документации

- **WHEN** the developer runs `dsbuilder docs generate --platform react`
- **THEN** the web delegate MUST run `npm run generate:docs -- --sdds <workspace .sdds>` for a generator directory or `dsbuilder-web-generator docs --sdds <workspace .sdds>` for an installed generator
- **AND** the shared CLI MUST use the generated tree in `.sdds/temp/docs` for its normal packaging and publishing workflow

#### Scenario: Пути источников и архива при DOCS_AGGREGATE

- **WHEN** `dsbuilder docs generate --platform react --output <archive>` запускает агрегацию
- **THEN** аргументами подкоманды генератора MUST быть только `--sdds <workspace .sdds>`; дополнительные аргументы делегата и путь архива в команду генератора не передаются
- **AND** генератор MUST записать дерево в `<workspace .sdds>/temp/docs`, а Kotlin CLI MUST записать итоговый архив в `<archive>`
- **AND** при нестандартной раскладке генератор MUST получить пути к сайту и манифесту библиотеки из окружения процесса (`DSBUILDER_REACT_DOCS_SITE` и `DSBUILDER_REACT_DOCS_PACKAGE`)
- **AND** флаги `--site` и `--package-json` доступны при прямом вызове `dsbuilder-web-generator docs`

#### Scenario: Тема и компоненты генерируются раздельно

- **WHEN** the delegate runs the `THEME` capability with a generator directory
- **THEN** it MUST run `npm run generate:theme -- --sdds <workspace .sdds> --out <output>`
- **WHEN** the delegate runs the `COMPONENTS` capability with a generator directory
- **THEN** it MUST run `npm run generate:components -- --sdds <workspace .sdds> --out <output>`
- **WHEN** the delegate runs the `DESIGN_SYSTEM` capability with a generator directory
- **THEN** it MUST run `npm run generate:ds -- --sdds <workspace .sdds> --out <output>` once
- **THEN** `<output>` MUST be the `--output` directory when it is given, otherwise `<workspace>/output`, where the workspace is the parent of `.sdds`
- **THEN** passthrough arguments (for example `--package`) MUST be passed as is after `--out`
- **THEN** the working directory MUST be the web generator directory and the output MUST go to the terminal

#### Scenario: Запуск установленного генератора

- **WHEN** the delegate runs `THEME`, `COMPONENTS` or `DESIGN_SYSTEM` without a generator directory
- **THEN** it MUST run `dsbuilder-web-generator <theme|components|ds> --sdds <workspace .sdds> --out <output>` followed by the passthrough arguments
- **THEN** `<output>` MUST be chosen by the same rule as for the generator directory
- **THEN** the working directory MUST be the workspace and the output MUST go to the terminal

#### Scenario: Окружение передаётся генератору

- **WHEN** the user sets `NPM_PACKAGE_SCOPE` before running `dsbuilder ... --platform react`
- **THEN** the generator process MUST receive that variable unchanged

#### Scenario: Результат без --output

- **WHEN** разработчик запускает `dsbuilder ds generate --platform react` без `--output` в проекте с `/repo/.sdds`
- **THEN** генератор MUST получить `--out /repo/output`
- **THEN** результат MUST NOT попадать в каталог генератора `js/cli`
