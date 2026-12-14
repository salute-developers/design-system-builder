## ADDED Requirements

### Requirement: Цветовое пространство базовой палитры

`dsbuilder palette fetch` SHALL выбирать цветовое пространство только флагом текущего запуска: значение `--color-space`, иначе `hex`. Допустимые значения — `hex` и `oklch`. Выбор SHALL NOT храниться в `.sdds/config.json`: конфиг общий для всех платформ проекта, а OKLCH поддерживает только web. CLI MUST NOT записывать значение флага в конфиг, в том числе когда сам создаёт конфиг с `--destination`. В `.sdds/palette/colors.json` SHALL лежать одна палитра — в выбранном пространстве.

#### Scenario: По умолчанию HEX

- **WHEN** `--color-space` не передан
- **THEN** CLI MUST прочитать `GET /api/projects/{projectId}/design-systems/catalog/palette` без параметра `colorSpace` и записать HEX-палитру

#### Scenario: OKLCH по флагу

- **WHEN** разработчик запускает `palette fetch --color-space oklch`
- **THEN** CLI MUST прочитать `GET /api/projects/{projectId}/design-systems/catalog/palette?colorSpace=oklch`
- **THEN** `colors.json` MUST быть `{ "base": { "red": { …, "500": "oklch(62.62% 0.2416 21.07)", … }, … } }` со значениями из ответа без преобразования
- **THEN** CLI MUST NOT менять `.sdds/config.json`

#### Scenario: Выбор не переживает запуск

- **WHEN** после `palette fetch --color-space oklch` разработчик запускает `palette fetch` без флага
- **THEN** CLI MUST записать HEX-палитру

#### Scenario: Неизвестное значение

- **WHEN** `--color-space` равно значению, отличному от `hex` и `oklch`
- **THEN** CLI MUST завершиться с кодом 1 ошибкой, которая называет значение и допустимые варианты, до выбора учётных данных и обращения к серверу
- **THEN** CLI MUST NOT записывать `colors.json`

#### Scenario: Тема в OKLCH

- **WHEN** выбрана тема (`--tenant` или `palette.tenant`) и передан `--color-space oklch`
- **THEN** CLI MUST завершиться с кодом 1 ошибкой `Theme palettes are available only in hex` до выбора учётных данных и обращения к серверу
- **THEN** CLI MUST NOT подменять палитру темы базовой и MUST NOT записывать `colors.json`

#### Scenario: Сервер без OKLCH-палитры

- **WHEN** CLI запросил `colorSpace=oklch`, а ответ пуст или в нём есть значение, которое не начинается с `oklch(`
- **THEN** CLI MUST завершиться с кодом 1 ошибкой о том, что сервер не поддерживает OKLCH-палитру, и MUST NOT записывать `colors.json`

#### Scenario: Вывод команды

- **WHEN** палитра загружена
- **THEN** вывод MUST называть цветовое пространство рядом с источником, например `Palette: base (oklch)`
