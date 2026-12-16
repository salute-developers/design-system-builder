## Why

Дизайнеры перевели общую палитру `general` в OKLCH. Это не пересчёт HEX, а новая палитра: светлота ступени одинакова у всех растяжек, ступень 50 больше не белая, добавлены растяжка `violet` и ступени 125 и 175 у серых растяжек. Пакету дизайн-системы нужна именно она, при этом токены и темы пока остаются на HEX. Сейчас OKLCH-палитры нет ни в DS Builder, ни в `dsbuilder palette fetch` (PLASMABLDR-305).

## What Changes

- ds-service хранит OKLCH-палитру `general` в отдельной таблице `palette_oklch` рядом с HEX-таблицей `palette`. Данные заливает миграция Flyway из файла дизайнеров: 20 растяжек, 306 ступеней, значения строками `oklch(L% C H)`. HEX-палитра, токены, темы, копия шаблона темы и раскрытие ссылок `[general.red.500]` не меняются.
- `GET /api/design-systems/catalog/palette` принимает параметр `colorSpace=hex|oklch`. Без параметра ответ прежний (HEX). С `oklch` ответ содержит строки OKLCH-палитры в том же формате. Изменять OKLCH-палитру через API нельзя.
- `dsbuilder palette fetch` и `ds fetch` получают флаг `--color-space hex|oklch` на один запуск; без флага — `hex`. Выбор не хранится в `.sdds/config.json`: конфиг общий для всех платформ проекта, а OKLCH поддерживает только web, и сохранённый выбор незаметно попадал бы в загрузки для других платформ. В `.sdds/palette/colors.json` по-прежнему лежит одна палитра — выбранная.
- Палитра темы бывает только в HEX: тема (`--tenant` или `palette.tenant`) вместе с `oklch` — ошибка до обращения к серверу.
- Web-генератор не меняется: строки `oklch(...)` попадают в `src/palette` как есть.

## Capabilities

### New Capabilities
- `oklch-palette-catalog`: хранение OKLCH-палитры в ds-service и её чтение через каталог палитры с параметром `colorSpace`.

### Modified Capabilities
- `cli-palette`: добавляет требование о выборе цветового пространства в `palette fetch`. Capability создаёт change `add-palette-fetch-generate`, который ещё не архивирован; этот change архивируется после него.
- `cli-ds`: добавляет флаг `--color-space` в `ds fetch`.

## Impact

- **backend-kt/ds-service**:
  - миграция Flyway со следующим свободным номером (на `origin/dev` сейчас `V54`): таблица и данные; подъём `MIGRATION_COUNT` в тестах Flyway;
  - `feature-tokens`: таблица Exposed, порт и репозиторий OKLCH-палитры, `ListPaletteUseCase` с цветовым пространством, разбор `colorSpace` в `PaletteRoutes`;
  - `openapi/documentation.yaml`: параметр `colorSpace` каталога и ответ `400 INVALID_COLOR_SPACE` (`route-manifest.json` query-параметры не описывает и не меняется);
  - интеграционный тест миграции и ручки.
- **frontend-kt**:
  - `feature-theme`: цветовое пространство в `FetchPaletteCommand`, запрос каталога с `colorSpace`, проверка ответа;
  - `:cli`: флаг `--color-space` у `palette fetch` и `ds fetch`, вывод пространства, `USAGE.md`.
- **js/cli**: без изменений кода и версии. Проверка, что пакет с OKLCH-строками собирается.
- Ручная доставка: ds-service с миграцией на стенды до выхода CLI. Иначе старый сервер вернёт HEX на `colorSpace=oklch`, и CLI откажет с понятной ошибкой.
