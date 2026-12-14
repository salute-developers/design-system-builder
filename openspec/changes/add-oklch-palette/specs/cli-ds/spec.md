## ADDED Requirements

### Requirement: Цветовое пространство в ds fetch

`dsbuilder ds fetch` SHALL принимать флаг `--color-space hex|oklch` на один запуск и передавать его шагу палитры, как `--color-space` у `palette fetch`. Без флага шаг палитры SHALL загружать HEX-палитру. Неизвестное значение и сочетание `palette.tenant` конфига с `oklch` SHALL проверяться до загрузки темы: ошибка в аргументах команды не должна оставлять на диске половину результата.

#### Scenario: ds fetch с OKLCH

- **WHEN** разработчик запускает `ds fetch --color-space oklch`, а `palette.tenant` в конфиге не задан
- **THEN** `ds fetch` MUST записать в `.sdds/palette/colors.json` OKLCH-палитру
- **THEN** CLI MUST NOT менять `.sdds/config.json` из-за флага

#### Scenario: ds fetch без флага

- **WHEN** разработчик запускает `ds fetch` без `--color-space`
- **THEN** шаг палитры MUST записать HEX-палитру, даже если прошлый запуск был с `--color-space oklch`

#### Scenario: ds fetch с темой и OKLCH

- **WHEN** в конфиге задан `palette.tenant`, а разработчик передал `--color-space oklch`
- **THEN** `ds fetch` MUST завершиться с кодом 1 ошибкой `Theme palettes are available only in hex` до загрузки темы
- **THEN** CLI MUST NOT выполнять сетевых запросов и MUST NOT записывать темы, компоненты и `colors.json`

#### Scenario: ds fetch с неизвестным пространством

- **WHEN** разработчик передал `--color-space rgb`
- **THEN** `ds fetch` MUST завершиться с кодом 1 ошибкой, которая называет значение и допустимые варианты, до загрузки темы и без записи файлов
