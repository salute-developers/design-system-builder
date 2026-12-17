## ADDED Requirements

### Requirement: Версия публикации платформенной документации

CLI `docs generate` SHALL брать версию публикации в `manifest.json` из двух источников: `artifact.version` из `meta/platform-context.json` дерева и `--artifact-version`. Опция `--artifact-version` MUST приниматься для любой платформы документации; пустое значение считается отсутствующим. Значение `0.0.0` в `artifact.version` дерева — заглушка `dsbuilder-ios` по умолчанию — MUST считаться несообщённой версией, а явный `--artifact-version 0.0.0` MUST отклоняться до платформенного шага. Заданную версию CLI MUST передавать платформенному инструменту агрегации; `dsbuilder-ios` получает её как `--artifact-version` и записывает в `meta/platform-context.json`. Если задан один источник, используется он; если оба — они MUST совпадать. Если версия не определена, CLI MUST завершиться ошибкой, называющей `--artifact-version`, и MUST NOT подставлять `0.0.0`.

#### Scenario: Инструмент платформы не сообщил версию

- **WHEN** разработчик запускает `dsbuilder docs generate --platform compose --artifact-version 0.12.0`, а дерево после агрегации не содержит `meta/platform-context.json`
- **THEN** `manifest.json` MUST содержать версию дизайн-системы `0.12.0`

#### Scenario: Версия из дерева и из опции расходятся

- **WHEN** `meta/platform-context.json` содержит `artifact.version` `0.385.0`, а передан `--artifact-version 0.386.0`
- **THEN** CLI MUST завершиться ошибкой, называющей обе версии
- **AND** CLI MUST NOT записывать архив

#### Scenario: Версия не определена

- **WHEN** дерево не содержит `artifact.version` и `--artifact-version` не передан
- **THEN** CLI MUST завершиться ошибкой, называющей `--artifact-version`
- **AND** CLI MUST NOT записывать архив

#### Scenario: Инструмент iOS записал заглушку версии

- **WHEN** `meta/platform-context.json` дерева SwiftUI содержит `artifact.version` `0.0.0`
- **THEN** при `--artifact-version 0.30.0` `manifest.json` MUST содержать версию `0.30.0`
- **AND** без `--artifact-version` CLI MUST завершиться ошибкой, называющей `--artifact-version`

#### Scenario: Версия передаётся инструменту iOS

- **WHEN** разработчик запускает `dsbuilder docs generate --platform swiftui --artifact-version 0.30.0` с платформенным шагом
- **THEN** CLI MUST вызвать `dsbuilder-ios docs aggregate` с `--artifact-version 0.30.0`
- **AND** `meta/platform-context.json` дерева и `manifest.json` MUST содержать одну и ту же версию `0.30.0`

#### Scenario: Явная заглушка версии

- **WHEN** разработчик передаёт `--artifact-version 0.0.0`
- **THEN** CLI MUST завершиться ошибкой до запуска платформенного инструмента и MUST NOT записывать архив

#### Scenario: Документация дизайна

- **WHEN** разработчик собирает документацию с `--platform design`
- **THEN** `--artifact-version` SHALL оставаться обязательной опцией агрегации дизайна, как раньше
