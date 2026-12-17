## MODIFIED Requirements

### Requirement: CLI ds fetch command

CLI SHALL предоставлять `dsbuilder ds fetch`, последовательно выполняющий загрузку темы, компонентов и палитры с одним выбранным контекстом, API URL, типом учётных данных и пользователем согласно общему выбору PAT/OAuth либо разрешённого анонимного чтения. Для публикации все загрузки из ДС SHALL использовать одну закреплённую границу (общий каталог базовой палитры границы не имеет); для черновика SHALL сохраняться живое чтение `draft` без обещания неизменности.

#### Scenario: Тема, затем компоненты, затем палитра

- **WHEN** пользователь запускает `dsbuilder ds fetch`
- **THEN** CLI MUST сначала загрузить темы, затем конфигурации компонентов, затем палитру
- **AND** все загрузки MUST использовать один контекст из `--design-system` либо локальной конфигурации и один API URL из общего resolver
- **AND** выбранный через `--api-key`, окружение или OAuth-сессию тип учётных данных и пользователь MUST сохраняться для всех загрузок
- **AND** `--platform` MUST передаваться загрузке компонентов, `--destination` — загрузкам темы и палитры, `--to` — загрузке компонентов
- **AND** граница чтения, выбранная загрузкой темы, MUST передаваться загрузке палитры так же, как загрузке компонентов
- **AND** источник палитры MUST выбираться по полю `palette.tenant` конфига, как у `palette fetch` без `--tenant`
- **AND** вывод MUST содержать результаты всех загрузок в формате отдельных команд

#### Scenario: Отказ загрузки темы

- **WHEN** загрузка темы завершается ошибкой
- **THEN** CLI MUST вывести ошибку и завершиться с кодом 1 без загрузки компонентов и палитры

#### Scenario: Отказ загрузки палитры

- **WHEN** темы и компоненты загружены, а загрузка палитры завершается ошибкой (пропуск базовой палитры без входа ошибкой не считается)
- **THEN** CLI MUST вывести ошибку палитры и завершиться с кодом 1
- **THEN** записанные файлы темы и компонентов MUST остаться на диске

#### Scenario: Базовая палитра без входа в ds fetch

- **WHEN** `ds fetch` выполняется с анонимными учётными данными (публичная ДС без PAT и OAuth), а `palette.tenant` в конфиге не задан
- **THEN** шаг палитры MUST быть пропущен без сетевых запросов с сообщением `Palette: skipped, the base palette requires sign-in. Run dsbuilder auth login or pass --api-key to fetch it.`
- **THEN** CLI MUST завершиться с кодом 0, если темы и компоненты загружены
- **THEN** CLI MUST NOT записывать и удалять `.sdds/palette/colors.json`: файл от прежнего запуска с входом остаётся и попадёт в следующую генерацию
- **WHEN** в конфиге задан `palette.tenant`
- **THEN** CLI MUST загрузить палитру темы анонимно, как `palette fetch`

#### Scenario: PAT отклонён при загрузке компонентов

- **WHEN** после успешной загрузки темы запрос компонентов с выбранным PAT получает `401` или `403`
- **THEN** CLI MUST вернуть соответственно `PAT_INVALID` или `FORBIDDEN` без обновления токена OAuth и смены учётных данных

#### Scenario: Прежние параметры ключа

- **WHEN** пользователь передаёт `--project-key-env`
- **THEN** команда MUST отклонить прежний параметр до сетевых запросов с указанием перехода на `--api-key` или `DSBUILDER_API_KEY`

#### Scenario: Публичная ДС без входа
- **WHEN** гость запускает `ds fetch` по ссылке либо полному локальному контексту
- **THEN** команда MUST разрешить публикацию один раз и передать её темам, компонентам, палитре темы, если шаг палитры не пропущен, и вспомогательным чтениям
- **THEN** появление новой публикации между этапами MUST NOT менять выбранную версию

#### Scenario: Проектная загрузка черновика
- **WHEN** участник запускает `ds fetch` без селектора и между этапами публикуется новый выпуск
- **THEN** все части MUST сохранять режим чтения активного `draft`, а не передавать `draftId` как `versionId`
- **THEN** команда MUST NOT выдавать результат за неизменный опубликованный снимок

### Requirement: CLI ds generate command

CLI SHALL provide `dsbuilder ds generate` that asks the platform delegate for the `DESIGN_SYSTEM` capability in
one run, with the same options as `theme generate` and `components generate`.

#### Scenario: Один вызов инструмента

- **WHEN** developer runs `dsbuilder ds generate`
- **THEN** CLI MUST resolve the platform the same way as the other generate commands
- **THEN** CLI MUST run the delegate once with `DESIGN_SYSTEM`, passing `--output`, `--tool` and the arguments after `--` unchanged
- **THEN** combining the theme, the components and the palette MUST be done by the platform tool, not by CLI

#### Scenario: Один пакет для React

- **WHEN** developer runs `dsbuilder ds generate --platform react -- --package`
- **THEN** the result MUST be one package with the theme and the components
- **THEN** the package MUST also contain the palette when `.sdds/palette/colors.json` exists
