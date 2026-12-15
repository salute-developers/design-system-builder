## 1. Конфиг и контракты платформ (frontend-kt)

- [x] 1.1 Добавить `ProjectPaletteConfig(tenant)` и поле `palette` в `ProjectConfig` и его кодек в `core-workspace`; поле не пишется, если его нет
- [x] 1.2 Тесты `ProjectConfigStoreAndCodecTest`: чтение и запись `palette`, сохранение поля при `updateTenants`/`updateTenantsPreservingAliases` и командах alias
- [x] 1.3 Добавить `Capability.PALETTE` в `core-platform`; web-делегат объявляет её и сопоставляет с командой генератора `palette` (`generate:palette` при `--tool`); Android и iOS её не объявляют
- [x] 1.4 Тесты делегатов: аргументы запуска web-делегата для `PALETTE`, отказ `PlatformCapabilityRunner` с названием возможности для `compose` и `ios` без запуска процесса

## 2. Домен и загрузка палитры (feature-theme)

- [x] 2.1 Доменные модели `TenantPalette`, `PaletteGroup`, `PaletteRamp`, `PaletteColors` и `PaletteColorsBuilder`: базовая палитра как группа `base`; группы темы — шаблон плюс растяжки группы со ступенями; порядок групп, растяжек и ступеней; ошибки конфликта ключей
- [x] 2.2 `PaletteTenantSelector`: совпадение по `id`, имени, затем `alias`
- [x] 2.3 Юнит-тесты сборки и выбора: пример из `theme-palette-api` (Accent с заменённым `general.green`), частичная растяжка группы, конфликт `shade` и ключа группы, тема не найдена
- [x] 2.4 Порт `RemotePaletteSource` и HTTP-адаптер: `GET …/tenants`, `GET …/palette`, `GET …/tenants/{id}/palette` с `boundaryQuery` и проверками ответа, как в `HttpRemoteThemeDataSource`; разбор `ThemePalette` (`groups`, `template`)
- [x] 2.5 `LocalPaletteConfigReader` поверх `ProjectConfigStore` (`palette.tenant`, alias тем) и `LocalPaletteWriter`: запись `.sdds/palette/colors.json` либо `<destination>/.sdds/palette/colors.json` с отступами; при ошибке файл не трогается
- [x] 2.6 `FetchPaletteUseCase` (выбор контекста, учётных данных и источника как у `FetchThemesUseCase`, внешний `readContext`, отказ `--destination` внутри проекта, понятная ошибка на `404` палитры темы) и регистрация в `ThemeApplicationModule`
- [x] 2.7 Тесты `FetchPaletteUseCaseTest` с поддельными источниками: база, тема из конфига, флаг важнее конфига, нет `--destination` без конфига, ошибка сервера без записи, опубликованная версия передаёт границу, внешний `readContext` доходит до всех трёх чтений, `404` палитры темы без записи и без подмены базовой, зарезервированные ключи

## 3. Команды CLI

- [x] 3.1 `:cli` `feature/palette/presentation`: группа `palette` с `fetch` (`--design-system`, `--api-key`, `--destination`, `--tenant`) и `generate` (`--platform`, `--output`, `--tool`, аргументы после `--`), регистрация в `RootCliCommand` и Koin
- [x] 3.2 `DsFetchCliCommand` в `:cli` и `DsCliPresentationModule`: шаг палитры после компонентов, `readContext` и `--destination` из шага темы, те же учётные данные; ошибка палитры — код 1, файлы темы и компонентов остаются; `palette fetch` и `palette generate` в `CLI_ANALYTICS_OPERATIONS`
- [x] 3.3 Тесты CLI-команд: вывод `palette fetch`, help `palette generate`, отказ неизвестной платформы; тесты `ds fetch`: ошибка палитры и передача границы из темы в палитру
- [x] 3.4 `frontend-kt/cli/USAGE.md`: раздел «Палитра», поле `palette` конфига, шаг палитры в `ds fetch`

## 4. Web-генератор (js/cli)

- [x] 4.1 `src/palette.ts`: чтение и проверка `<sdds>/palette/colors.json`, генерация `src/palette/index.ts` (`export const palette = … as const`, тип `Palette`, кавычки для ключей, не являющихся идентификаторами), CLI-опции как у `theme`
- [x] 4.2 Подключить команду `palette` в `bin/dsbuilder-web-generator.js` и скрипт `generate:palette` в `package.json`
- [x] 4.3 `package-output.ts`: часть `palette` в `writePackagePart`, экспорт `./palette` в корневом индексе при наличии каталога; `createPackageJSON` добавляет `palette` в `files` только при наличии палитры и `./palette` в `prebuild`
- [x] 4.4 `scripts/copy-linaria-components.sh`: при наличии `src/palette` копировать его в `src-css/palette` и дописывать `export * from './palette';` в `src-css/index.ts` и `src-css/index.d.ts`; пакет из одной палитры собирается без чтения stdin
- [x] 4.5 `ds.ts`: палитра при наличии `colors.json`, иначе заметка и удаление прежнего `src/palette`
- [x] 4.6 Тесты `palette.test.ts` и `package-output.test.ts`: содержимое `index.ts`, ошибка при отсутствии файла, сохранение других частей, `generate:ds` с файлом и без него, `files` и `prebuild` пакета; тест скрипта `copy-linaria-components.sh` на временном каталоге (тема + палитра, только палитра) с проверкой `src-css/index.ts` и `src-css/index.d.ts`
- [x] 4.7 README `js/cli`; minor-подъём версии (`npm version minor --no-git-tag-version`) в `package.json` и `package-lock.json`

## 4а. Конфиг при загрузке палитры с --destination

- [x] 4а.1 `LocalPaletteFileWriter`: с `--destination` создавать `<destination>/.sdds/config.json` из контекста, как `theme fetch`; существующий конфиг той же ДС переиспользовать, чужой — отказ без записи; общая сборка конфига из контекста для темы и палитры
- [x] 4а.2 Тесты CLI: `palette fetch --destination` создаёт конфиг и после него `palette generate` находит проект; `ds fetch --destination` (конфиг от темы) проходит; конфиг другой ДС — отказ без `colors.json`
- [x] 4а.3 Описание группы `ds` в справке CLI упоминает палитру

## 4б. Замечания ревью

- [x] 4б.1 `js/cli`: `palette` всегда в `files` пакета; тест «палитра добавлена в готовый пакет без --package» со сборкой и `npm pack`
- [x] 4б.2 `js/cli`: `ds` пропускает палитру только при отсутствии файла, иные ошибки чтения — отказ без удаления `src/palette`
- [x] 4б.3 `js/cli`: тесты — `ds` без `--package` с палитрой, скрипт сборки «компоненты + палитра», `constructor`/`prototype` на уровнях растяжки и ступени, `bin palette` без `--package`
- [x] 4б.4 `feature-theme`: `FetchPaletteUseCaseTest` (граница в режиме темы во всех чтениях, ошибка сервера кроме 404 без записи, отказ без конфига и `--destination` до сети)
- [x] 4б.5 `feature-theme`: ошибки ввода-вывода при записи палитры — понятная ошибка с кодом 1
- [x] 4б.6 `feature-theme`: с `--destination` и существующим конфигом той же ДС учитывать его `palette.tenant` и alias
- [x] 4б.7 Тесты CLI: `palette generate --platform compose` — отказ с названием возможности без процесса; `ds fetch --destination` целиком; сообщение iOS-делегата
- [x] 4б.8 `frontend-kt/AGENTS.md`: палитра в `ds fetch` и `platform-web`

## 4в. Базовая палитра целиком

- [x] 4в.1 `HttpRemoteThemeDataSource.fetchBasePalette` читает `GET /api/projects/{projectId}/design-systems/catalog/palette` мимо проверки границы (`getDecoded` без `expectedSystem`, `expectedReadContext`, `required`; без `boundaryQuery`); `theme fetch` (`tenants/palette.json`) по-прежнему читает палитру ДС через `fetchPalette`
- [x] 4в.2 `FetchPaletteUseCase`: при анонимных учётных данных базовый режим отказывает ошибкой `Base palette requires sign-in…` до сети; иначе сначала читает `tenants` на границе (проверка ДС, граница результата), затем каталог
- [x] 4в.3 Тесты: базовый режим запрашивает `tenants`, затем каталог без границы; в `colors.json` есть растяжка без ссылок токенов; `ds fetch` в базовом режиме с непустым `readContext` темы проходит; ошибочная ДС — ошибка без `colors.json` и без конфига при `--destination`; анонимный базовый режим — ошибка без запросов, анонимный режим темы работает
- [x] 4в.4 `cli/USAGE.md`: базовая палитра — общая палитра стенда целиком
- [x] 4в.5 Проверка на локальном стенде: `palette fetch` для `check253` даёт 55 растяжек (19 `general` + 36 `additional`)

## 4г. Анонимный ds fetch, заготовка пакета, запись colors.json

- [x] 4г.1 `FetchPaletteCommand.skipBaseWithoutSignIn` и результат `FetchPaletteResult.Skipped`: при анонимных учётных данных базовый режим с флагом пропускается без сети и без записи; `ds fetch` ставит флаг и выводит пропуск с кодом 0; ветка `Skipped` в `PaletteCliCommands`
- [x] 4г.2 Тесты: `FetchPaletteUseCaseTest` (пропуск без запросов и записи, тема анонимно не пропускается, флаг без анонимности не влияет); `DsBuilderCliTest` — анонимный `ds fetch` публичной ДС завершается с кодом 0 и сообщением, прежний `colors.json` не меняется; анонимный `palette fetch` по-прежнему отказывает
- [x] 4г.3 `js/cli`: проверка заготовки в `--out` без `--package` (массив `files` без `palette`, скрипт без `src/palette`); `generate:palette` отказывает до изменений, `generate:ds` пропускает палитру с предупреждением; тесты на заготовке 0.4.x, без `package.json`, без `files`; подъём версии не нужен, `0.5.0` не опубликована
- [x] 4г.4 `core-workspace`: `WorkspaceFileSystem.atomicReplace(source, target)` (по умолчанию копия и удаление, только для тестов), в адаптерах JVM, macOS, Windows и Node — те же вызовы, что у `CredentialStoreFileSystem.atomicReplace`; macOS `writeText`/`writeBytes` проверяют результаты `fwrite` и `fclose`
- [x] 4г.5 `LocalPaletteFileWriter` пишет временный файл с уникальным именем и заменяет `colors.json` через `atomicReplace`, при ошибке удаляет временный файл; тесты на ошибку записи и ошибку замены с сохранением прежнего файла и без временных файлов
- [x] 4г.6 `cli/USAGE.md` и README `js/cli`: пропуск палитры в анонимном `ds fetch` (прежний `colors.json` остаётся), заготовка прежней версии (`palette generate` отказывает, `ds generate` пропускает палитру)
- [x] 4г.7 Подсказка для устаревшей заготовки ведёт к `ds --package` и предупреждает, что он заменяет весь `src`; `palette --package` — только для пакета из одной палитры; тесты на текст ошибки и предупреждения

## 5. Локальные проверки

- [x] 5.1 `cd frontend-kt && ./gradlew build`
- [x] 5.2 `cd js && npm run build`; `cd js/cli && npm run typecheck && npm test`
- [x] 5.3 `openspec validate add-palette-fetch-generate --strict`
- [x] 5.4 Сквозная проверка: `npm run generate:palette -- --sdds <фикстура> --package --name demo --out <tmp>`, затем в пакете `npm install && npm run build`; убедиться, что `palette/index.js` и `es/palette/index.js` есть, а `import { palette } from 'demo/palette'` и из корня возвращают один объект (скриптом `node -e` в каталоге-потребителе с установленным `.tgz`); повторная сборка после удаления `src/palette` не оставляет каталог `palette`

## 6. Внешние проверки до архивации

- [ ] 6.1 [внешняя проверка] `dsbuilder palette fetch` на дев-стенде (`gateway-dev.design-system-builder.ru`) для ДС с изменённой палитрой темы: без `palette` в конфиге получается группа `base`; с `palette.tenant` — все группы; цвет `accent.<shade>.<step>` совпадает с `token-values` токена Accent с той же `paletteRef`
- [ ] 6.2 [внешняя проверка] `dsbuilder ds fetch` и `ds generate --platform react -- --package --name demo` на том же проекте: пакет собирается, импорт `'<пакет>/palette'` работает
