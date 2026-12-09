# documentation-bundle-ingestion Specification

## Purpose
Приём архива документации: авторизация, безопасное ограниченное чтение и проверка манифеста.

## Requirements
### Requirement: Авторизация публикации документации
Documentation service MUST требовать permission `documentation:write` для публикации bundle. User actor получает permission через grants effective project role; project key actor — только при наличии точного scope `documentation:write`; `system_admin` использует global override canonical policy.

#### Scenario: Owner публикует bundle
- **WHEN** сервис получает trusted actor context с `actorType = user` и `projectRole = owner`
- **THEN** policy evaluator SHALL разрешить `documentation:write`
- **AND** сервис SHALL продолжить прием bundle

#### Scenario: Maintainer публикует bundle
- **WHEN** сервис получает trusted actor context с `actorType = user` и `projectRole = maintainer`
- **THEN** policy evaluator SHALL разрешить `documentation:write`
- **AND** сервис SHALL продолжить прием bundle

#### Scenario: Editor публикует bundle
- **WHEN** сервис получает trusted actor context с `actorType = user` и `projectRole = editor`
- **THEN** policy evaluator SHALL разрешить `documentation:write`
- **AND** сервис SHALL продолжить прием bundle

#### Scenario: Viewer не может публиковать bundle
- **WHEN** сервис получает trusted actor context пользователя с ролью `viewer`
- **THEN** сервис MUST вернуть `403 Forbidden`
- **AND** сервис MUST NOT сохранять bundle или создавать ingestion job

#### Scenario: Project key публикует с write scope
- **WHEN** сервис получает trusted actor context с `actorType = project_key`, совпадающим trusted `projectId` и scope `documentation:write`
- **THEN** сервис SHALL разрешить продолжить прием bundle

#### Scenario: Project key публикует без write scope
- **WHEN** сервис получает trusted actor context с `actorType = project_key`, но без scope `documentation:write`
- **THEN** сервис MUST вернуть `403 Forbidden`
- **AND** сервис MUST NOT читать multipart body, сохранять bundle или создавать ingestion job

#### Scenario: Trusted context отсутствует
- **WHEN** upload поступает без обязательного trusted actor/project context
- **THEN** сервис MUST отклонить запрос
- **AND** сервис MUST NOT доверять одноименным headers, не прошедшим через Gateway

### Requirement: Multipart contract для tar.gz
Endpoint MUST принимать `multipart/form-data` с ровно одной file part `bundle`, содержащей gzip-сжатый USTAR archive. ZIP и другие archive formats SHALL NOT поддерживаться в первой версии.

#### Scenario: Валидная bundle part
- **WHEN** запрос содержит одну file part `bundle` с валидным gzip/USTAR payload
- **THEN** сервис SHALL потоково принять archive без загрузки полного файла в память

#### Scenario: Bundle part отсутствует или повторяется
- **WHEN** multipart request не содержит part `bundle` либо содержит несколько parts с таким именем
- **THEN** сервис MUST вернуть `400 Bad Request`
- **AND** сервис MUST NOT создавать bundle или job

#### Scenario: Формат определяется по содержимому
- **WHEN** filename или `Content-Type` заявляет `tar.gz`, но payload не является валидным gzip-сжатым USTAR archive
- **THEN** сервис MUST отклонить payload независимо от filename и media type

#### Scenario: ZIP archive не поддерживается
- **WHEN** part `bundle` содержит ZIP archive
- **THEN** сервис MUST вернуть `415 Unsupported Media Type`

### Requirement: Ограниченное и безопасное чтение archive
Сервис MUST применять конфигурируемые limits к compressed и uncompressed данным и MUST проверять безопасность каждого TAR entry без извлечения entries на файловую систему.

#### Scenario: Превышен compressed limit
- **WHEN** размер принятого compressed payload превышает configured limit
- **THEN** сервис MUST прервать прием и вернуть `413 Payload Too Large`
- **AND** сервис MUST удалить временные данные запроса

#### Scenario: Archive является decompression bomb
- **WHEN** суммарный uncompressed size, размер entry или число entries превышает соответствующий configured limit
- **THEN** сервис MUST прекратить чтение archive и вернуть `413 Payload Too Large`

#### Scenario: Archive содержит небезопасный path
- **WHEN** TAR entry содержит absolute path, `..`, NUL или duplicate normalized path
- **THEN** сервис MUST отклонить archive
- **AND** диагностика SHALL содержать только bundle-relative path

#### Scenario: Archive содержит link или special entry
- **WHEN** TAR archive содержит symbolic link, hard link, device или иной entry, не являющийся regular file или directory
- **THEN** сервис MUST отклонить archive

### Requirement: Приемочная валидация manifest v1
Сервис MUST найти единственный root-level `manifest.json`, разобрать его как UTF-8 JSON и проверить минимальный package contract до сохранения bundle.

#### Scenario: Manifest поддерживаемой версии принят
- **WHEN** `manifest.json` содержит `schemaVersion = "1.0"`, непустые `designSystem.id`, `designSystem.version`, `platform` и поддерживаемые artifacts
- **THEN** сервис SHALL продолжить приемочную валидацию

#### Scenario: Manifest отсутствует или расположен не в корне
- **WHEN** archive не содержит root-level `manifest.json`
- **THEN** сервис MUST отклонить archive
- **AND** сервис MUST NOT создавать ingestion job

#### Scenario: Schema version не поддерживается
- **WHEN** `manifest.json` содержит неизвестный `schemaVersion`
- **THEN** сервис MUST вернуть `422 Unprocessable Entity` со стабильным machine-readable error code

#### Scenario: Resolved docs contract отсутствует
- **WHEN** manifest не объявляет `RESOLVED_DOCS` с path `docs.json` и format `dsb-resolved-docs-v1`
- **THEN** сервис MUST вернуть `422 Unprocessable Entity`

#### Scenario: Объявленный artifact отсутствует
- **WHEN** manifest объявляет file или directory artifact, которого нет в archive
- **THEN** сервис MUST вернуть acceptance diagnostic с code `MISSING_ARTIFACT` и bundle-relative artifact path

#### Scenario: Дополнительный файл разрешен
- **WHEN** archive содержит безопасный файл, не объявленный отдельным artifact в manifest, например `meta/samples.json`
- **THEN** сервис SHALL NOT отклонять archive только из-за наличия этого файла

#### Scenario: Глубокая валидация отложена
- **WHEN** manifest проходит приемочную валидацию
- **THEN** upload endpoint SHALL NOT парсить `docs.json`, markdown или info-artifacts для семантической валидации

### Requirement: Проверка design system в project
До сохранения bundle сервис MUST проверить, что `manifest.designSystem.id` доступен в trusted project context, вызвав ds-service `GET /api/design-systems/{designSystemId}` с полученными от Gateway trusted headers.

#### Scenario: Design system принадлежит project
- **WHEN** ds-service успешно возвращает design system для `manifest.designSystem.id` и trusted `X-Project-Id`
- **THEN** сервис SHALL продолжить сохранение bundle

#### Scenario: Design system не найдена в project
- **WHEN** ds-service возвращает `404` для пары trusted project/design system
- **THEN** сервис MUST вернуть `404 Not Found` с code `DESIGN_SYSTEM_NOT_FOUND`
- **AND** сообщение MUST NOT раскрывать, существует ли design system в другом project
- **AND** bundle/job MUST NOT быть созданы

#### Scenario: Db-service временно недоступен
- **WHEN** ownership request завершается timeout или ответом `5xx`
- **THEN** сервис MUST вернуть `503 Service Unavailable`
- **AND** bundle/job MUST NOT быть созданы

### Requirement: Immutable raw bundle и metadata
После успешной авторизации, приемочной валидации и ownership-проверки сервис MUST сохранить исходный `tar.gz` byte-for-byte в configured S3-compatible bucket и MUST записать его metadata отдельно от содержимого archive.

#### Scenario: Raw bundle сохранен
- **WHEN** все синхронные проверки успешно завершены и сервис впервые принимает этот архив в проекте
- **THEN** сервис SHALL выполнить S3 `PutObject` исходных compressed bytes по уникальному object key, включающему trusted `projectId` и новый `bundleId`
- **AND** сервис SHALL сохранить bucket, object key, SHA-256, compressed/uncompressed sizes, manifest snapshot, actor audit context и время загрузки

#### Scenario: S3 временно недоступен
- **WHEN** S3 `PutObject` завершается timeout или server error
- **THEN** сервис MUST вернуть `503 Service Unavailable`
- **AND** сервис MUST сохранить резерв для повтора, не создавая готовое к обработке задание

#### Scenario: Повторная и одновременная загрузка одного архива
- **WHEN** после авторизации и проверки принадлежности ДС поступают запросы с одинаковым SHA-256 исходных compressed bytes в одном проекте
- **THEN** для активной или обрабатываемой публикации каждый успешный ответ SHALL вернуть одни и те же `bundleId` и `jobId`
- **AND** при одновременной первой загрузке SHALL появиться один raw object, одно задание обработки и один префикс публикации
- **AND** повтор после публикации MUST сохранить активный указатель и содержимое S3

#### Scenario: Повтор ранее заменённого архива
- **WHEN** получен архив заменённой публикации, а очистка её объектов ещё не начиналась
- **THEN** сервис SHALL атомарно отменить ожидающую очистку и повторно поставить прежнее задание в очередь с теми же идентификаторами
- **AND** активный указатель SHALL переключиться только после успешной обработки
- **AND** если очистка уже началась, сервис SHALL вернуть 503 для повтора после её окончания
- **AND** после полной очистки допустима новая загрузка с новыми идентификаторами

#### Scenario: Persistence завершается ошибкой
- **WHEN** S3 object сохранён, но commit создания metadata и job не подтверждён
- **THEN** сервис SHALL отдельным чтением проверить committed metadata и вернуть прежние идентификаторы при подтверждённом commit
- **AND** при отсутствии подтверждения сервис SHALL вернуть 503
- **AND** при rollback резерв, зафиксированный до `PutObject`, SHALL сохранить идентификаторы для повтора
- **AND** повтор SHALL использовать тот же ключ S3 и при уже существующем объекте проверить SHA-256 и размер

### Requirement: S3 configuration и readiness
Documentation service MUST получать endpoint, region, bucket, credentials, path-style mode, prefix и timeouts S3 client из environment/application configuration и MUST проверять доступность configured bucket без автоматического создания production bucket.

#### Scenario: Local MinIO bucket подготовлен
- **WHEN** root `docker-compose.local.yml` запускает local stack
- **THEN** MinIO init service SHALL создать configured documentation bucket до readiness documentation service

#### Scenario: Production bucket доступен
- **WHEN** documentation service запускается с production S3 configuration
- **THEN** readiness check SHALL выполнить `HeadBucket` для заранее созданного bucket
- **AND** credentials MUST NOT попадать в logs или database

#### Scenario: Bucket недоступен
- **WHEN** configured bucket отсутствует или S3 credentials не позволяют выполнить `HeadBucket`
- **THEN** readiness check MUST сообщить, что service не готов принимать traffic

### Requirement: Создание ingestion job в accepted
Сервис MUST атомарно создать metadata bundle и связанную ingestion job со статусом `accepted`; после commit upload transaction job SHALL стать входом асинхронного documentation processing pipeline и MAY переходить в дальнейшие ingestion states независимо от HTTP upload request.

#### Scenario: Bundle принят
- **WHEN** raw bundle сохранен и database transaction успешно завершена
- **THEN** сервис MUST вернуть `202 Accepted`
- **AND** response DTO SHALL содержать `bundleId`, `jobId` и первоначальный `status = "accepted"`

#### Scenario: Тяжёлая обработка не выполняется в upload request
- **WHEN** ingestion job создана upload endpoint
- **THEN** endpoint MUST NOT выполнять глубокую валидацию, нормализацию, индексацию или публикацию до ответа `202`
- **AND** background worker MAY claim-ить committed job после завершения transaction

#### Scenario: Worker не запускается
- **WHEN** ingestion job создана в рамках upload endpoint
- **THEN** upload transaction SHALL оставить её в статусе `accepted`
- **AND** upload handler SHALL NOT запускать глубокую валидацию, нормализацию, индексацию или публикацию
- **AND** background worker MAY независимо claim-ить committed job только после завершения transaction

#### Scenario: Worker временно отключён
- **WHEN** background worker disabled или недоступен
- **THEN** committed job SHALL оставаться `accepted`
- **AND** upload contract SHALL оставаться успешным

### Requirement: Безопасная диагностика приема
Все ошибки upload endpoint MUST использовать стабильные machine-readable codes и MUST NOT раскрывать server filesystem paths, credentials, internal URLs или содержимое archive.

#### Scenario: Acceptance validation возвращает структурированные ошибки
- **WHEN** archive или manifest нарушает приемочный контракт
- **THEN** JSON response SHALL содержать массив `errors`
- **AND** каждая ошибка SHALL содержать `code`, `message` и опциональный bundle-relative `path`

#### Scenario: Внутренняя ошибка не раскрывает инфраструктуру
- **WHEN** storage, database или downstream request завершается внутренней ошибкой
- **THEN** публичный response MUST NOT содержать stack trace, JDBC URL, storage root, credential или внутренний URL ds-service

### Requirement: Project-scoped endpoint приема documentation bundle
Gateway SHALL предоставлять `POST /api/projects/{projectId}/documentation/bundles`, защищать его существующей project-scoped аутентификацией и направлять запрос в новый documentation service как `POST /documentation/bundles` вместе с trusted actor/project context.

#### Scenario: Gateway направляет upload в documentation service
- **WHEN** аутентифицированный клиент отправляет `POST /api/projects/project-a/documentation/bundles`
- **THEN** Gateway SHALL проверить доступ actor к `project-a`
- **AND** Gateway SHALL передать запрос новому documentation service по внутреннему пути `/documentation/bundles`
- **AND** Gateway SHALL явно заменить client-provided `X-Actor-*` и `X-Project-*` headers значениями Auth Helper

#### Scenario: Маршрута удалённого docs-сервиса нет
- **WHEN** клиент обращается к `/api/projects/project-a/docs/...`
- **THEN** Gateway SHALL NOT проксировать запрос в удалённый сервис `documentation-generator` и SHALL NOT объявлять upstream `docs_service_api`
- **AND** маршрут `/api/projects/{projectId}/documentation` SHALL по-прежнему проксироваться в `documentation_service_api` с `auth_request /_auth_project`

