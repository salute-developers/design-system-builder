# Локальная генерация

Генератор пакета лежит в `src/generator`: сборщики темы и компонентов, заготовка пакета (`constants`) и
манифесты и шаблоны компонентов (`templates`). CLI читает локальные данные, раскрывает ссылки на палитру
из `.sdds` и передаёт их генератору. Структура результата темы (`themes`, `css`, `tokens`) сохраняется;
содержимое файлов может отличаться от удалённого `cli/theme-builder` в обработке отсутствующих значений,
старых токенов Plasma и форматировании.
Нужны только зависимости самого CLI (`npm ci` в `js/cli`).
`generate:theme`, `generate:components`, `generate:palette` и `generate:ds` загружают `js/.env`, если он есть. Scope
генерируемого пакета задаёт необязательная `NPM_PACKAGE_SCOPE`, по умолчанию `@sddsjs`; переменная
действует и при запуске через `dsbuilder` (`NPM_PACKAGE_SCOPE=@acme dsbuilder ds generate --platform react`).
`generate:api-meta` переменных окружения не требует.

Тема и компоненты генерируются раздельно, как у Android: `generate:theme` — только тема,
`generate:components` — только компоненты, `generate:palette` — только палитра (см. «Палитра»);
`generate:ds` — все части одним запуском, а с `--package` —
папка одного полного пакета (`dsbuilder ds generate`). Из общего CLI их запускает
`dsbuilder theme generate --platform react` и `dsbuilder components generate --platform react`:
делегат платформы `web` берёт этот каталог по `--tool` или переменной `DSBUILDER_WEB_TOOL`, а без них —
установленный пакет (см. «npm-пакет»).

Из `js/cli`:

```sh
dsbuilder components fetch --platform react
npm run generate:theme
npm run generate:components
```

Входные данные:

- `.sdds/components/` — выгрузка `dsbuilder components fetch`: `meta.json` (состав пакета) и
  `<component>_<style>_config.json` (значения).
- `src/data/web-adapter.json` — встроенный в CLI массив записей по `componentName`: имена и описания компонентов, дочерние
  компоненты `compose` (по ним раскладываются папки пакета) и шаблоны web-параметров по стилям
  (свойство → параметр → шаблон вроде `0 $1`). Файл единственный: web-плагин превью берёт его из
  пакета генератора (`@sddsjs/design-system-builder-generator/web-mapping`). Шаблоны в базу не заносятся. `--web <каталог>` подменяет источник на `<каталог>/web-adapter.json`,
  например на выгрузку базы `.sdds/web`, которую пишет `dsbuilder components fetch` для React.
- Web-параметры свойств — из аннотаций токенов `@salutejs/plasma-new-hope`, установленного в
  `js/cli`. `generate:components` собирает их на каждый запуск тем же кодом, что и
  `generate:api-meta` (см. ниже), поэтому они всегда соответствуют установленной версии; файл
  `web-api-meta.json` для генерации не нужен. Версия печатается в начале запуска.
- `src/web-mapping/` — правила, по которым генератор переводит конфигурацию в web-параметры ядра и переменные темы:
  типы API-меты, суффиксы состояний, `web-adapter.json` и подстановка шаблонов, `compose`-связи, px → `rem`,
  поле и имена переменных типографики, имена переменных цвета, имена экспортов ядра по манифесту. Чистые функции
  без Node.js и без импорта ядра; пакет публикует их точкой входа `./web-mapping`, их переиспользует web-плагин
  превью. Сюда попадает только то, чем пользуется сам генератор.
- `.sdds/tenants/<тема>/meta.json` и `web/*.json` — тема. Темой считается каждый каталог в `.sdds/tenants`,
  где есть `meta.json`; каталоги без него, скрытые каталоги и символические ссылки пропускаются.
- `.sdds/tenants/palette.json` — палитра, общая для всех тем.
- `.sdds/config.json` — необязателен. Из него берутся путь к палитре (`palettePath`) и, для `--tenant`,
  имя темы и её каталог (`directoryPath`).

CLI собирает из них прежнюю модель генератора: свойство — ключ в конфиге, его web-параметры —
записи маппингов с тем же `id` без `state` (имена состояний генератор выводит сам),
шаблон, имя и описание компонента — из `web-adapter.json`. Тип свойства берётся из выгрузки, а не из аннотации:
аннотация описывает CSS-значение целиком (`itemPadding: 0 8px` — `value`), а выгрузка — то, что
лежит в модели (`dimension`, раскладываемый шаблоном `0 $1`).

Можно указать другой каталог `.sdds`, каталог выгрузки (`--components`), каталог web-данных
(`--web`), tenant темы (`--tenant`, у `generate:theme` и `generate:ds`), имя и версию пакета:

```sh
npm run generate:ds -- --sdds ../../cli/.sdds --tenant plasma_homeds_default --package --name my-ds --ds-version 0.1.0
```

Без `--tenant` в `src/theme` попадают все темы из `.sdds/tenants` в порядке имён каталогов: у каждой свои
`themes/<имя>__dark.ts`, `themes/<имя>__light.ts` и CSS, индекс `themes/index.ts` экспортирует все. Имя темы
в файлах — поле `name` её `meta.json`; оно должно быть идентификатором и не повторяться.
`--tenant <name>` оставляет одну тему: имя ищется среди tenants в `config.json`, а если его там нет —
среди каталогов `.sdds/tenants`.

Файл `tokens/index.ts` один на пакет: переменные у тем общие, а запасные значения берутся из темы по
умолчанию — первой по имени каталога или заданной `--default-tenant <name>` (ищется так же, как `--tenant`).

Имя пакета задаёт `--name`: оно обязательно только с `--package` — на исходники `src` имя
не влияет. Версия — `0.1.0`, `--core-version` задаёт версию `@salutejs/plasma-new-hope`.

Результат пишется в `--out` (по умолчанию `js/cli/output`); каждая команда заменяет только свою часть:

- без флагов — исходники `src/theme` или `src/components`; `src/index.ts` экспортирует то, что
  лежит в `src` (компоненты верхнего уровня и тему, если она есть);
- с `--package` — папка пакета из одной части без сборки и архива: `package.json`, конфиги сборки
  (rollup, babel, tsconfig), `scripts` и `src`. `src` заменяется целиком, остальное содержимое каталога
  (`node_modules`, `package-lock.json`) остаётся. В пакете компонентов нет темы: её CSS-переменные
  приложение подключает пакетом темы.

```sh
npm run generate:theme -- --package --name base
npm run generate:components -- --package --name base
npm run generate:ds -- --package --name base
```

## Палитра

`npm run generate:palette` (`dsbuilder-web-generator palette`, из общего CLI — `dsbuilder palette generate
--platform react`) читает `.sdds/palette/colors.json`, который пишет `dsbuilder palette fetch`: объект групп
`{ "<группа>": { "<растяжка>": { "<ступень>": "<цвет>" } } }` — одна группа `base` для базовой палитры ДС или
группы темы (`neutral`, `accent`, `status`, `data`, `syntax` и пользовательские). Результат — `src/palette/index.ts`:

```ts
// Generated by DS Builder, do not change this manually!
export const palette = {
    neutral: { red: { 50: '#FFFFFF', 500: '#FF293E', 1000: '#120809' } },
    'Мои цвета': { red: { 500: '#E31227' } },
} as const;

export type Palette = typeof palette;
```

Ключи, которые не являются идентификаторами TypeScript, пишутся в кавычках, номера ступеней — числами; в JS
числовые ключи перечисляются по возрастанию. Опции — как у `generate:theme` (`--sdds`, `--out`, `--name`,
`--ds-version`, `--core-version`, `--package`). Без файла или с файлом другой формы команда завершается ошибкой
с путём к файлу и ничего не пишет.

Пакет с палитрой экспортирует её подпутём и из корня:

```ts
import { palette } from '@sddsjs/my-ds/palette';
import { palette as samePalette } from '@sddsjs/my-ds';
```

Сборка кладёт палитру в каталоги `palette` и `es/palette` пакета. `palette` в `files` есть всегда, как `theme`:
npm пропускает отсутствующий путь, а палитра, добавленная позже без `--package`, попадёт в архив. `generate:ds`
добавляет палитру, если файл есть; без файла печатает заметку и удаляет прежний `src/palette` из `--out`, а иная
ошибка чтения файла (права, каталог вместо файла) прерывает генерацию без изменений в `--out`.

Заготовка пакета от генератора до палитры (0.4.x) её не соберёт: в `package.json` массив `files` без `palette`
или `scripts/copy-linaria-components.sh` без `src/palette`. На такой заготовке в `--out` без `--package`
`generate:palette` отказывает до изменений, а `generate:ds` генерирует тему и компоненты и пропускает палитру
с предупреждением, не трогая `src/palette`; ошибка и предупреждение называют устаревший файл. Обновить файлы
сборки можно только перегенерацией всего пакета: `ds --package` (`dsbuilder ds generate --platform react --
--package --name <name>`) заменяет `package.json`, скрипты сборки и весь `src` темой, компонентами и палитрой.
`palette --package` заменяет `src` одной палитрой и подходит только для пакета из одной палитры. Без `package.json`, без поля `files` или без скрипта проверки нет.

Папку пакета собирают и упаковывают сами: `npm install` (запускает `prepare`, то есть `npm run build`)
и `npm pack`. Сборка копирует CSS темы, собирает компоненты babel, CSS-версию rollup и типы tsc;
eslint в ней нет, и `src` она не меняет. CLI не обращается к бэкенду и не публикует пакет.
`component-configs.json` генерацией не используется.

# npm-пакет

`js/cli` публикуется в npm как `@sddsjs/design-system-builder-generator` с командой
`dsbuilder-web-generator`. Её ставит `dsbuilder toolchain install web` в `~/.dsbuilder/toolchains/web`
(`npm install --global --prefix`, без `sudo`), и через неё делегат `web` генерирует React без клона
репозитория. Нужны Node.js 22+ и npm.

```sh
dsbuilder-web-generator theme|components|palette|ds [опции npm run generate:*]
dsbuilder-web-generator --version
```

Подкоманды повторяют `generate:theme`, `generate:components`, `generate:palette` и `generate:ds` с теми же опциями; без
`--sdds` и `--out` команда читает `./.sdds` и пишет в `./output` текущего каталога. Точка входа —
`bin/dsbuilder-web-generator.js`: она подключает загрузчик `tsx` и вызывает `main(args)` из `src/*.ts`.
Поэтому `tsx`, `typescript`, `@salutejs/plasma-new-hope`, `@salutejs/plasma-tokens-utils`, `fs-extra`,
а также `react` и `react-dom` лежат в `dependencies`: последние две закрепляют peer-зависимости
`plasma-new-hope`, без них `npm install --global` зацикливается на подборе версии React.
Временный каталог сборки создаётся в системном `tmpdir`, а не в каталоге пакета.

Служебные файлы заготовки пакета (`src/generator/constants`) хранятся без точки — `gitignore`,
`npmignore`, `npmrc` — и получают её при копировании в сгенерированный пакет: npm не включает
`.gitignore` и `.npmrc` в опубликованный архив, а вложенный `.npmignore` исключил бы `tsconfig.json`.

## Публикация

Пакет публикуется отдельным шагом текущего GitHub Actions workflow `publish-cli-release.yml` перед
`@sddsjs/design-system-builder-cli`. Оба пакета готовятся из точного CLI-тега, но версия генератора
остаётся из `js/cli/package.json`, а версия полного CLI — из `cli-vX.Y.Z`. Workflow выполняет
`npm ci`, проверку типов, тесты и глобальную проверку установки до упаковки и публикует готовый tarball.
Нужен secret `NPM_TOKEN` с правами обоих пакетов в `@sddsjs`; он доступен только шагам публикации.
Совпадающая опубликованная версия проверяется по `dist.integrity` и пропускается. При другом
содержимом нужен подъём версии; workflow не создаёт версии/коммиты автоматически. Сбой второго
пакета оставляет первый опубликованным, повтор продолжает без перезаписи.

Ручной `npm publish` пользователем с правом записи пакета в `@sddsjs` также поддерживается:

1. Поднять `version` в `package.json` (`npm version patch --no-git-tag-version`) и закоммитить.
2. Проверить архив: `npm pack --dry-run` (нет тестов, `.sdds`, `output`; есть `bin`, `src`, шаблоны
   и `src/generator/constants`) и `sh scripts/check-global-install.sh` — глобальная установка архива в
   отдельный prefix и генерация из постороннего каталога; с путём к `.sdds` в аргументе генерируется
   дизайн-система целиком. С `DSBUILDER=<путь к собранному dsbuilder>` скрипт ещё ставит распакованный
   каталог пакета без `node_modules` через `dsbuilder toolchain install web --from <каталог>` с временным
   `HOME` и генерирует установленным генератором.
3. `npm publish` в `js/cli`: `prepublishOnly` запускает проверку типов и тесты, `publishConfig.access`
   равен `public`.

Сначала публикуется генератор, затем выпускается `dsbuilder` (`cli-vX.Y.Z`), который его ставит:
иначе установщики CLI выведут предупреждение о ненайденном пакете.

# Метаданные Style API

`npm run generate:api-meta` строит машиночитаемый `api-meta.json` по JSDoc-аннотациям CSS-токенов
React-компонентов. Метаданные связывают внутренние токены компонента со свойствами общего конфига,
не меняя runtime компонента, и нужны генераторам конфигов и другим инструментам дизайн-системы.

## Импорт компонента из plasma

Корневой `src/index.ts` пакета с компонентами реэкспортирует из ядра компоненты без конфига темы, которые не заводятся в ДС
(`CORE_REEXPORTS` в `src/package-output.ts`, сейчас `SSRProvider`). Компонент с `requiresTheme: true` в манифесте
(`ViewContainer`: вид берёт наборы переменных `viewContainer` темы пакета) генерируется только в пакет с темой: `generate:ds`
или `generate:components` без `--package` при существующей `src/theme`; иначе генератор пропускает его с предупреждением.

Инструменты только для этого репозитория — `import:plasma`, `seeds:update` и дополнения сидов — лежат в `local/` и в
npm-пакет генератора не публикуются.

`npm run seeds:update -- --from <пакет> --component=<X>[:<appearance>] [--dependency=<Родитель>:<Ребёнок>:reuse]` переносит
названные компоненты и appearance из пакета компонентов в `component-seeds.json` ds-service, из которого заполняется каждая
новая дизайн-система; остальные записи не меняются. Ссылка на токен из `token-definitions.json` пишется `token`, остальное —
`value`, состояния — отдельными значениями с `state`, шаблоны web-параметров не пишутся. Пакет — результат импорта из ядра и
sdds-serv, а не выгрузка стенда. После записи обновляется контрольная сумма в `ComponentSeedsResourceTest`.
Поверх данных пакета команда накладывает дополнения сидов `local/data/seed-overrides.json` (`--overrides <файл>`): значения
пересечений, которых нет в plasma (правило `TextField` `size: xs` + `labelPlacement: inner` → `labelPlacement: none`).
Значение рантайм-пропа (`enum`) пишется литералом `value`, а не ссылкой на токен. `--overrides-only` накладывает дополнения
на текущий файл сидов без пакета.

`npm run import:plasma -- --component=<X>` читает конфиг `packages/sdds-serv/src/components/<X>/<X>.config.ts`
и токены `packages/plasma-new-hope/src/components/<X>/<X>.tokens.ts` из клона plasma (`--plasma=`, `PLASMA_DIR`,
по умолчанию `~/Documents/work/plasma`) и пишет записи компонента в `.sdds/components` в том же native-формате,
что отдаёт `dsbuilder components fetch`: файл `<component>_<style>_config.json` на каждый appearance и запись в
`meta.json`. Имена токенов темы и web-значения формы берутся из выгрузки `dsbuilder theme fetch` в
`.sdds/tenants/<тема>/` (`--theme=`, иначе единственная тема или `base_default`); без темы инструмент
останавливается. Манифест генератора `src/generator/templates/<X>/component.json` он пишет сам. Шаблоны
многозначных CSS-значений (`0.25rem $1`) он печатает в отчёте фрагментом записи `web-adapter.json`: их
переносят в `src/data/web-adapter.json`, в пакет, манифест и ds-service они не попадают.
Если рядом лежит `.sdds/web/web-api-meta.json` (вывод `generate:api-meta`), типы свойств сверяются с
аннотациями глобального слоя, расхождения попадают в «ТРЕБУЕТ РЕШЕНИЯ»; радиус, не совпавший с `round.*`,
закрывается токеном через `--shape=<prop>=<round.x>`. Без `--apply` — отчёт без записи; `--remove --apply`
убирает записи компонента из пакета; `--manifest --apply` пересобирает только манифест. В базу пакет заливает `dsbuilder components push --platform react --from .sdds/components --apply`.
Порядок шагов и правила модели — в `.claude/skills/add-component/SKILL.md`.

## Как это работает

1. Компонент экспортирует объект `tokens` из `*.tokens.ts`.
2. Над каждым токеном пишется JSDoc-комментарий с тегами Style API.
3. При сборке компонентов аннотации вырезаются из JS-файлов и остаются только в `.d.ts`, которые публикуются вместе с пакетом.
4. Генератор разбирает `*.tokens.d.ts` установленного пакета (или `*.tokens.ts` исходников) через TypeScript Compiler API, проверяет аннотации и собирает `api-meta.json`.

```ts
export const tokens = {
    /** @styleType color */
    buttonColor: '--plasma-button-color',
    /** @styleType color @styleProp buttonColor @styleState hovered */
    buttonColorHover: '--plasma-button-color-hover',
    /** @styleType color @deprecated {@link buttonColor} */
    buttonTextColor: '--plasma-button-text-color',
    /** @styleType typography @styleProp buttonLabelStyle @stylePart fontFamily */
    buttonFontFamily: '--plasma-button-font-family',
};
```

## Теги

| Тег | Обязателен | Значение |
| --- | --- | --- |
| `@styleType <type>` | да | Тип свойства, см. ниже. |
| `@styleProp <id>` | нет | `id` свойства общего конфига. По умолчанию совпадает с ключом токена (1 к 1). |
| `@stylePart <part>` | для `typography` и `component_style` | Часть составного свойства. Для `typography`: `fontFamily`, `fontSize`, `fontStyle`, `fontWeight`, `letterSpacing`, `lineHeight`. |
| `@styleState <state>` | нет | Состояние, к которому относится токен. У свойства должен быть токен без состояния. |
| `@styleComponent <A> [<B> ...]` | нет | Компоненты, к которым относится токен, через пробел, — если один словарь обслуживает несколько компонентов. По умолчанию — компонент файла. |
| `@deprecated {@link <token>}` | нет | Токен устарел, замена — указанный токен. Стандартный тег: редакторы зачёркивают использования токена. |

Поддерживаемые типы: `value`, `boolean`, `integer`, `float`, `dimension`, `color`, `typography`,
`shape`, `shadow`, `icon`, `component_style`.

Аннотации преобразуются в параметры metadata:

```json
[
  { "paramName": "buttonColor", "type": "color", "id": "buttonColor" },
  { "paramName": "buttonColorHover", "type": "color", "id": "buttonColor", "state": "hovered" },
  { "paramName": "buttonTextColor", "type": "color", "id": "buttonTextColor", "deprecated": { "message": "Используйте вместо buttonColor" } },
  { "paramName": "buttonFontFamily", "type": "typography", "id": "buttonLabelStyle", "part": "fontFamily" }
]
```

## Генерация

Пакет компонентов ставится в devDependencies `js/cli`, затем из `js/cli`:

```sh
npm run generate:api-meta -- --package @salutejs/plasma-new-hope
npm run generate:api-meta -- --package @salutejs/plasma-new-hope --out ./api-meta.json
npm run generate:api-meta -- --source ../../../plasma/packages/plasma-new-hope/src --out ./api-meta.json
```

| Опция | Значение |
| --- | --- |
| `--package <name>` | Установленный пакет, из которого читаются `.d.ts`. |
| `--source <dir>` | Папка с `*.tokens.ts` или `*.tokens.d.ts`, например исходники в монорепозитории. |
| `--out <file>` | Куда записать метаданные. По умолчанию `<sdds>/web/web-api-meta.json`. Генерации компонентов файл не нужен: она собирает маппинги сама. |
| `--sdds <dir>` | Каталог `.sdds` для пути по умолчанию (по умолчанию `js/cli/.sdds`). |

Генератор находит пакет в `node_modules` текущей папки или её родителей и читает
`types/**/*.tokens.d.ts`. Метаданные соответствуют установленной версии пакета; имя и версия
выводятся в консоль, но в файл не записываются:

```json
[{ "componentName": "Button", "params": [] }]
```

Генерировать можно только из версий пакета, опубликованных с аннотациями. Компоненты и параметры
сортируются, поэтому повторный запуск по тем же исходникам создаёт идентичный файл.

## Какие файлы и словари читаются

- Файлы `*.tokens.ts`, `*.tokens.d.ts`, а также `tokens.ts` и `tokens.d.ts`. Компонент по умолчанию — имя файла без суффикса (`Button.tokens.ts` → Button) или имя папки для `tokens.ts` (`Skeleton/tokens.ts` → Skeleton).
- Токен с `@styleComponent` попадает во все перечисленные компоненты: так один словарь описывает несколько компонентов (`Tabs/tokens.ts` → Tabs, TabItem, IconTabItem).
- Словарь — экспорт `tokens`, а если его нет, единственный экспорт с именем `*Tokens` (например, `treeTokens` в `Tree`, `tableTokens` в `Table`). Внутренние `privateTokens` и `innerTokens` не читаются.
- Файл без словаря (например, только с `classes`) даёт компонент с пустым `params`.
- Словарь без единой аннотации считается ещё не размеченным и пропускается.
- Папки `_beta` и `Tour/components/Card` не читаются.

## Проверки

Полная проверка аннотаций выполняется при сборке пакета компонентов: в `plasma-new-hope` это
`scripts/checkAnnotations.mjs` в `postbuild`. Поэтому в опубликованные `.d.ts` попадает только
корректная разметка.

Генератор проверяет лишь то, без чего нельзя построить метаданные:

- в размеченном словаре у каждого токена есть `@styleType`;
- имена компонентов уникальны, иначе генератор завершается ошибкой со списком файлов.

## Аннотации в сборке

В `plasma-new-hope` скрипт `scripts/stripAnnotations.mjs` удаляет комментарии с тегами `@style*`
из `*.tokens.js` после сборки каждого движка (`postbuild:css`, `postbuild:styled-components`,
`postbuild:emotion`). Остальные комментарии, включая `#__PURE__`, не затрагиваются, а `.d.ts`
сохраняют аннотации для подсказок в редакторе.

## Возможные улучшения

- Формализовать набор состояний и при необходимости поддержать комбинации состояний.
- Уточнить семантику `component_style`, если появится необходимость ссылаться на Style API другого компонента.
- Добавить версию формата и JSON Schema для `api-meta.json`.
