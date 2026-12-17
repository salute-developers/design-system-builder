## MODIFIED Requirements

### Requirement: Команды исполняемого файла

`dsbuilder-web-generator` SHALL предоставлять подкоманды `theme`, `components`, `palette` и `ds` с теми же опциями и
результатом, что `npm run generate:theme`, `npm run generate:components`, `npm run generate:palette` и `npm run generate:ds`, и подкоманду
`api-meta`, которая строит web API-мету тем же кодом, что `npm run generate:api-meta`.

#### Scenario: Дополнительные условия — Команды исполняемого файла

- **WHEN** потребитель использует исполняемый файл или функции web-генератора
- **THEN** Для `api-meta` пакет
  компонентов (`--package`, по умолчанию `@salutejs/plasma-new-hope`) SHALL искаться от текущего каталога вверх по
  `node_modules`, а результат SHALL записываться в файл `--out`; без `--out` подкоманда SHALL завершаться ошибкой. Подкоманда
  `manifests` SHALL записывать в файл `--out` все манифесты `src/generator/templates/<X>/component.json` одним JSON
  `{ "<X>": <манифест> }`; без `--out` она SHALL завершаться ошибкой.

#### Scenario: Подкоманда повторяет скрипт репозитория

- **WHEN** пользователь запускает `dsbuilder-web-generator ds --sdds <каталог .sdds> --out <каталог> --package --name base`
- **THEN** результат MUST совпадать с результатом `npm run generate:ds` с теми же аргументами
- **THEN** код возврата MUST быть ненулевым при ошибке генерации

#### Scenario: Мета из ядра текущего каталога

- **WHEN** в каталоге с установленным `@salutejs/plasma-new-hope` выполняется `dsbuilder-web-generator api-meta --out public/api-meta.json`
- **THEN** файл MUST совпадать с результатом `npm run generate:api-meta -- --package @salutejs/plasma-new-hope --out <файл>` для той же версии ядра
- **THEN** ядро MUST искаться в `node_modules` от текущего каталога вверх, а не в зависимостях пакета генератора

#### Scenario: Ядро не установлено

- **WHEN** `dsbuilder-web-generator api-meta --out <файл>` запускается в каталоге, где ни в нём, ни выше нет `@salutejs/plasma-new-hope`
- **THEN** команда MUST завершиться с ненулевым кодом, назвав пакет, и MUST NOT создать файл

#### Scenario: Манифесты одним файлом

- **WHEN** выполняется `dsbuilder-web-generator manifests --out manifests.json`
- **THEN** файл MUST содержать запись для каждой папки `src/generator/templates/<X>` с `component.json`, с тем же содержимым

#### Scenario: Нет файла результата

- **WHEN** пользователь запускает `dsbuilder-web-generator api-meta` или `manifests` без `--out`
- **THEN** команда MUST завершиться с ненулевым кодом и MUST NOT писать файлы внутри установленного пакета

#### Scenario: Версия и справка

- **WHEN** пользователь запускает `dsbuilder-web-generator --version`
- **THEN** команда MUST напечатать только версию пакета и завершиться с кодом 0
- **WHEN** пользователь запускает `dsbuilder-web-generator` без подкоманды или с неизвестной подкомандой
- **THEN** команда MUST напечатать список подкоманд и завершиться с ненулевым кодом

#### Scenario: Подкоманда палитры

- **WHEN** пользователь запускает `dsbuilder-web-generator palette --sdds <каталог .sdds> --out <каталог>`
- **THEN** результат MUST совпадать с результатом `npm run generate:palette` с теми же аргументами
- **THEN** список подкоманд в справке MUST содержать `palette`
