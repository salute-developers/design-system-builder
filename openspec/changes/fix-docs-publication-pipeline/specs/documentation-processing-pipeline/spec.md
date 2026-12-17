## MODIFIED Requirements

### Requirement: Глубокая валидация документации
Worker MUST проверить schema `docs.json`, navigation, уникальность page paths, безопасные существующие `contentRefs`, UTF-8 markdown, subjects, local markdown links/assets и declared artifacts до нормализации.

#### Scenario: Content reference отсутствует
- **WHEN** page ссылается на отсутствующий content file
- **THEN** job MUST получить error `MISSING_CONTENT_REF` с bundle-relative path
- **AND** candidate MUST NOT быть опубликована

#### Scenario: Page path повторяется
- **WHEN** итоговая navigation содержит один page path более одного раза
- **THEN** deep validation MUST завершиться blocking error

#### Scenario: Страница без subjects
- **WHEN** валидная page не содержит subjects
- **THEN** validator SHALL сохранить warning
- **AND** warning MUST NOT блокировать публикацию

#### Scenario: Ссылка на страницу без расширения
- **WHEN** markdown содержит локальную ссылку `../focus`, файла `focus` рядом нет, а файл `focus.md` существует внутри bundle
- **THEN** validator SHALL считать ссылку разрешённой
- **AND** validator MUST NOT сохранять diagnostic для этой ссылки

#### Scenario: Ссылка на отсутствующую страницу
- **WHEN** локальная ссылка markdown не разрешается ни в файл, ни в `<путь>.md` внутри bundle
- **THEN** validator SHALL сохранить warning `MISSING_LOCAL_LINK` с bundle-relative path исходной страницы и целью ссылки в сообщении
- **AND** warning MUST NOT блокировать публикацию
- **AND** ссылка на каталог (`../button/`) разрешается только при существовании файла по точному пути, иначе это тот же warning

#### Scenario: Ссылка со схемой URI
- **WHEN** markdown содержит ссылку со схемой, отличной от `http`, `https` и `mailto`, например `ftp://user:password@host/file` или `file:///Users/name/note.md`
- **THEN** validator SHALL сохранить warning `UNSUPPORTED_LINK_SCHEME` с bundle-relative path исходной страницы
- **AND** validator MUST NOT разрешать такую ссылку как путь bundle
- **AND** diagnostic MUST NOT содержать цель ссылки, учётные данные или локальный путь

#### Scenario: Картинка отсутствует
- **WHEN** markdown-картинка ссылается на отсутствующий файл
- **THEN** job MUST получить error `MISSING_LOCAL_ASSET`
- **AND** candidate MUST NOT быть опубликована

#### Scenario: Ссылка выходит за пределы bundle
- **WHEN** локальная ссылка абсолютна или после нормализации, в том числе с добавленным `.md`, указывает за пределы bundle
- **THEN** job MUST получить error `UNSAFE_LOCAL_REFERENCE`

### Requirement: Единая диагностика processing
Job MUST сохранять diagnostics с `level`, `code`, `message` и optional `path`, `artifactType`, `subject`, `details`; diagnostics MUST NOT раскрывать filesystem paths, credentials или internal URLs. Ответ статуса задания MUST содержать `publicationId` только для статуса `published` и объект `failure` с кодом и сообщением последнего отказа для любого статуса, кроме `published`, если отказ был сохранён.

#### Scenario: Клиент читает опубликованное задание
- **WHEN** authorized client запрашивает status задания со статусом `published`
- **THEN** response SHALL содержать `publicationId` активированной публикации и сохранённые warnings

#### Scenario: Клиент читает failed job
- **WHEN** authorized client запрашивает status failed job
- **THEN** response SHALL вернуть сохранённые diagnostics с bundle-relative paths
- **AND** response SHALL содержать объект `failure` с `code`, `message` и `retryable`

#### Scenario: Задание без отказа
- **WHEN** authorized client запрашивает status задания, которое не получало отказа
- **THEN** поле `failure` MUST отсутствовать или быть `null`

#### Scenario: Задание опубликовано после временного сбоя
- **WHEN** задание получило временный отказ, было повторено и опубликовано
- **THEN** response MUST NOT содержать `failure`

#### Scenario: Задание ещё не опубликовано
- **WHEN** authorized client запрашивает status задания в обработке или со статусом `failed`
- **THEN** response MUST NOT содержать `publicationId`, даже если идентификатор кандидата уже зарезервирован

## ADDED Requirements

### Requirement: Журнал исхода обработки задания
Worker MUST записывать в структурированный журнал исход каждой попытки обработки задания: публикацию, повтор или окончательный отказ, а также задания, переведённые в `failed` из-за исчерпания попыток. Запись MUST содержать идентификатор задания и для отказа — его код; запись MUST NOT содержать credentials, содержимое документации и внутренние пути временных каталогов.

#### Scenario: Задание опубликовано
- **WHEN** worker переключает активную публикацию на candidate задания
- **THEN** журнал SHALL содержать запись уровня info с идентификаторами задания и публикации

#### Scenario: Задание отклонено
- **WHEN** задание завершается статусом `failed`
- **THEN** журнал SHALL содержать запись уровня warn с идентификатором задания и кодом отказа

#### Scenario: Попытки исчерпаны
- **WHEN** worker переводит в `failed` задания, исчерпавшие попытки
- **THEN** журнал SHALL содержать запись уровня warn с идентификатором каждого такого задания

#### Scenario: Задание отправлено на повтор
- **WHEN** временный отказ ставит задание на повторную попытку
- **THEN** журнал SHALL содержать запись уровня warn с идентификатором задания, номером попытки и кодом отказа
