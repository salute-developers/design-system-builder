## Why

Палитра дизайн-системы — базовая или настроенная в теме по группам — сейчас доступна только в редакторе DS Builder. Пользователи сгенерированного web-пакета не могут импортировать цвета палитры, как из `@salutejs/plasma-colors`, и собирают их вручную (PLASMABLDR-305). Существующий `.sdds/tenants/palette.json` эту задачу не решает: это общая палитра ДС без правок тем, и нужна она генераторам только для раскрытия ссылок `[general.red.500]` в значениях токенов.

## What Changes

- Новая команда `dsbuilder palette fetch` загружает палитру и пишет `.sdds/palette/colors.json`: один объект `{ <группа>: { <растяжка>: { <ступень>: <цвет> } } }`.
  - Если в `.sdds/config.json` задано `"palette": { "tenant": "<имя, alias или id>" }` или передан `--tenant`, источник — палитра этой темы. В файл попадают все её группы (`neutral`, `accent`, `status`, `data`, `syntax` и пользовательские), в каждой — полный набор растяжек с цветами, вычисленными так же, как для токенов этой группы.
  - Иначе источник — общая палитра стенда целиком (`GET …/design-systems/catalog/palette`, растяжки `general` и `additional`) одной группой `base`.
- Новая команда `dsbuilder palette generate` делегирует генерацию инструменту платформы через новую возможность делегата `PALETTE`. Поддерживает её только React; Android и iOS отвечают «не поддерживается».
- Web-генератор (`js/cli`, `@sddsjs/design-system-builder-generator`) получает команду `dsbuilder-web-generator palette` (`npm run generate:palette`). Она пишет `src/palette` с единственным экспортом `palette` — объектом всех групп. Пакет даёт импорт `import { palette } from '<пакет>/palette'` и тот же экспорт из корня пакета.
- `ds fetch` после темы и компонентов выполняет `palette fetch`. `ds generate` для React включает палитру в пакет, если `.sdds/palette/colors.json` есть.
- В `.sdds/config.json` появляется необязательное поле `palette`. `theme fetch`, `theme alias` и другие команды, переписывающие конфиг, его сохраняют. Прежние версии `dsbuilder` конфиг с этим полем не прочитают: кодек конфига строгий.
- `.sdds/tenants/palette.json` и раскрытие ссылок генераторами Android, iOS и web не меняются.

## Capabilities

### New Capabilities

- `cli-palette`: команды `dsbuilder palette fetch` и `palette generate`, выбор источника палитры, формат `.sdds/palette/colors.json`, поле `palette` в конфиге проекта.

### Modified Capabilities

- `cli-ds`: `ds fetch` дополнительно загружает палитру; `ds generate` для React включает палитру.
- `cli-platform-delegates`: возможность делегата `PALETTE`, команда `palette generate` в списке команд генерации.
- `platform-web-delegate`: web-делегат объявляет `PALETTE` и запускает `generate:palette` или `dsbuilder-web-generator palette`.
- `web-generator-package`: подкоманда `palette` исполняемого файла генератора.
- `local-web-generation`: генерация палитры в web-пакет и её экспорт.

## Impact

- **frontend-kt**:
  - `feature-theme` — use case загрузки палитры, HTTP-источник чтения базовой палитры и палитры темы, запись `colors.json`;
  - `core-workspace` — поле `palette` в `ProjectConfig` и его кодеке;
  - `core-platform` — `Capability.PALETTE`;
  - `platform-web` — сопоставление `PALETTE` с командой генератора;
  - `:cli` — команды `palette fetch|generate`, шаг палитры в `DsFetchCliCommand`, операции аналитики CLI и документация `USAGE.md`.
- **js**: `js/cli` — команда `palette`, шаг палитры в `ds`, `src/palette`, сборка палитры в `copy-linaria-components.sh`, `files` и `prebuild` в `package.json` пакета, README, minor-подъём версии генератора. Web-плагин превью в plasma не затрагивается: палитру он не читает.
- **backend-kt**: без изменений. Используются существующие `GET …/{designSystemId}/tenants` и `GET …/tenants/{tenantId}/palette` (`tenants:read`) с той же границей чтения версии, что у `theme fetch`, и общий каталог `GET /api/projects/{projectId}/design-systems/catalog/palette` (`tokens:read`) без границы.
