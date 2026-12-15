## Why

В клиенте остался генератор базовой темы из старого пути создания дизайн-системы через db-service. После переезда на ds-service его никто не вызывает: запрос создания дизайн-системы не несёт значений темы, а значения токенов ds-service строит при создании темы. При этом генератор занимает около 26,5 тыс. строк и содержит ошибку переноса из plasma: `shiftAccentColor` пишет прозрачность в старой записи «1 + альфа» (`[1.2]`, `[1.3]`), которую ds-service отклоняет. Из-за этой ошибки старые дизайн-системы на деве не импортируются на прод. Пока код лежит в репозитории, его легко принять за действующий источник значений и чинить не там.

## What Changes

- Удалить приватный метод `generateThemeData` класса `DesignSystem` и импорты, нужные только ему.
- Удалить `buildDefaultTheme`, функции `createDefault*Tokens` всех семи типов токенов и тип `ThemeConfig`.
- Удалить каталоги таблиц значений `controllers/themeBuilder/tokens/*/default`.
- Удалить `shiftAccentColor`, `updateColorSaturation` и `getPaletteColorByValue` из `utils/color.ts`, файл `controllers/themeBuilder/tokens/color/utils.ts`, константу `baseColors` из `types/constants.ts` и тип `Grayscale`: после удаления генератора у них нет вызовов.
- Удалить пример `examples/buildDefaultThemeWithUserConfig.ts` и обновить `controllers/themeBuilder/README.md`.
- Сборка темы из данных ds-service (`buildTheme`, `create*Tokens`), классы токенов, запись темы в файл и тестовая тема `buildMockTheme` не меняются.

## Capabilities

### New Capabilities

### Modified Capabilities
- `web-design-system-workflow`: фиксируется уже действующее поведение — запрос создания дизайн-системы из клиента не передаёт значений темы. Поведение не меняется; требование закрепляет его после удаления генератора.

## Impact

- js: `apps/client` — `controllers/designSystem`, `controllers/themeBuilder` (`themes/builders.ts`, `tokens/*/creators.ts`, `tokens/*/default`, `types/theme.ts`, `tokens/color/utils.ts`, `examples`, `README.md`), `utils/color.ts`, `types/constants.ts`. Публичных API, данных и конфигурации изменение не касается.
- backend-kt и frontend-kt не меняются. Исправление уже записанных значений `[1.x]` и `rgb()` в базе стендов в этот Change не входит.
