## MODIFIED Requirements

### Requirement: Обработка результата приемки

CLI SHALL декодировать boundary DTO upload endpoint и SHALL выдавать deterministic output и exit code без раскрытия credentials или внутренних подробностей. После приёма CLI по умолчанию SHALL дождаться завершения обработки задания через `GET /api/projects/{projectId}/documentation/ingestion-jobs/{jobId}` с тем же credential и SHALL вывести итог обработки.

#### Scenario: Bundle принят без ожидания

- **WHEN** пользователь запускает `dsbuilder docs publish --no-wait` и gateway возвращает `202 Accepted` с валидными `bundleId`, `jobId` и `status = accepted`
- **THEN** CLI SHALL вывести все три значения
- **AND** CLI MUST NOT запрашивать статус задания
- **AND** команда SHALL завершиться с exit code `0`

#### Scenario: Документация опубликована

- **WHEN** bundle принят и статус задания в пределах времени ожидания становится `published`
- **THEN** CLI SHALL вывести `bundleId`, `jobId`, `publicationId` и число предупреждений с их `code`, `message` и `path`
- **AND** команда SHALL завершиться с exit code `0`

#### Scenario: Обработка завершилась отказом

- **WHEN** bundle принят и статус задания становится `failed`
- **THEN** CLI SHALL вывести `jobId`, код и сообщение отказа и blocking diagnostics с `code`, `message` и `path`
- **AND** команда MUST завершиться с exit code `1`

#### Scenario: Время ожидания истекло

- **WHEN** статус задания не стал `published` или `failed` до истечения `--wait-timeout` (по умолчанию 600 секунд)
- **THEN** CLI SHALL вывести `jobId` и последний известный статус и сообщить, что обработка продолжается
- **AND** команда MUST завершиться с exit code `1`

#### Scenario: Статус задания недоступен

- **WHEN** запрос статуса возвращает `401`, `403`, `404` или завершается transport failure до первого успешного ответа
- **THEN** CLI SHALL вывести `bundleId` и `jobId` и предупреждение, что результат обработки прочитать не удалось
- **AND** команда SHALL завершиться с exit code `0`, потому что bundle принят
- **AND** CLI MUST NOT повторять upload

#### Scenario: Временная ошибка опроса

- **WHEN** запрос статуса возвращает `429`, `5xx` или тело, которое не удаётся разобрать
- **THEN** CLI SHALL повторить запрос на следующем шаге опроса до истечения `--wait-timeout`
- **AND** неизвестные поля ответа статуса MUST NOT считаться ошибкой разбора

#### Scenario: Success body некорректен

- **WHEN** gateway возвращает successful HTTP status, но response body не соответствует accepted response contract
- **THEN** команда MUST завершиться с exit code `1` с безопасной ошибкой decoding
- **AND** CLI MUST NOT печатать raw response body

## ADDED Requirements

### Requirement: Длинные пути в архиве документации

CLI `docs generate` SHALL упаковывать в `tar.gz` файлы с путями любой длины в пределах лимитов сервиса. Путь, который не помещается в поля `name` и `prefix` USTAR, MUST записываться расширенным заголовком PAX с записью `path`; пути, помещающиеся в USTAR, MUST записываться как раньше.

#### Scenario: Имя файла длиннее 100 байт

- **WHEN** дерево документации содержит `assets/screenshots/<имя файла длиной 107 байт>.png`
- **THEN** CLI SHALL записать перед файлом заголовок PAX с полным путём
- **AND** стандартный `tar` и `commons-compress` SHALL прочитать файл под исходным путём

#### Scenario: Путь длиннее лимита сервиса

- **WHEN** относительный путь файла или каталога в дереве длиннее 255 байт UTF-8 (`ArchiveLimits.maxPathBytes` сервиса по умолчанию)
- **THEN** CLI MUST завершиться ошибкой до открытия выходного архива
- **AND** ошибка MUST называть путь, его длину в байтах и лимит

#### Scenario: Служебное имя PAX-заголовка

- **WHEN** длинный путь содержит не-ASCII символы
- **THEN** служебное имя PAX-заголовка MUST состоять только из печатных ASCII-символов, а полный путь MUST передаваться записью `path`

#### Scenario: Короткий путь

- **WHEN** путь помещается в поля USTAR
- **THEN** CLI MUST NOT добавлять заголовок PAX для этого файла
