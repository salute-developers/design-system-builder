## MODIFIED Requirements

### Requirement: Multipart contract для tar.gz
Endpoint MUST принимать `multipart/form-data` с ровно одной file part `bundle`, содержащей gzip-сжатый USTAR archive. Расширенные заголовки PAX (POSIX.1-2001) для путей, не помещающихся в поля USTAR, MUST приниматься; путь из PAX-заголовка проходит те же проверки безопасности, что и путь USTAR. ZIP и другие archive formats SHALL NOT поддерживаться в первой версии.

#### Scenario: Валидная bundle part
- **WHEN** запрос содержит одну file part `bundle` с валидным gzip/USTAR payload
- **THEN** сервис SHALL потоково принять archive без загрузки полного файла в память

#### Scenario: Длинный путь в PAX-заголовке
- **WHEN** archive содержит перед regular file расширенный заголовок PAX с записью `path` длиннее полей USTAR
- **THEN** сервис SHALL использовать путь из PAX-заголовка как путь файла
- **AND** сервис MUST NOT считать сам PAX-заголовок отдельным entry archive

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

### Requirement: S3 configuration и readiness
Documentation service MUST получать endpoint, region, bucket, credentials, path-style mode, prefix и timeouts S3 client из environment/application configuration и MUST проверять доступность configured bucket без автоматического создания production bucket. S3 client MUST вычислять и проверять контрольные суммы только для операций, которым они обязательны, чтобы запись работала в S3-совместимых хранилищах без поддержки `aws-chunked` с trailer-суммами.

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

#### Scenario: Запись в SberCloud OBS без переменных AWS SDK
- **WHEN** сервис записывает raw bundle или объект публикации в хранилище, отклоняющее `aws-chunked` с trailer-суммой, и переменные `AWS_REQUEST_CHECKSUM_CALCULATION`/`AWS_RESPONSE_CHECKSUM_VALIDATION` не заданы
- **THEN** запрос `PutObject` MUST отправляться без trailer-суммы и завершаться успешно

### Requirement: Безопасная диагностика приема
Все ошибки upload endpoint MUST использовать стабильные machine-readable codes и MUST NOT раскрывать server filesystem paths, credentials, internal URLs или содержимое archive. Причина внутреннего отказа MUST записываться в журнал сервиса.

#### Scenario: Acceptance validation возвращает структурированные ошибки
- **WHEN** archive или manifest нарушает приемочный контракт
- **THEN** JSON response SHALL содержать массив `errors`
- **AND** каждая ошибка SHALL содержать `code`, `message` и опциональный bundle-relative `path`

#### Scenario: Внутренняя ошибка не раскрывает инфраструктуру
- **WHEN** storage, database или downstream request завершается внутренней ошибкой
- **THEN** публичный response MUST NOT содержать stack trace, JDBC URL, storage root, credential или внутренний URL ds-service

#### Scenario: Отказ хранилища виден в журнале
- **WHEN** запись raw bundle в S3 завершается ошибкой и клиент получает `STORAGE_UNAVAILABLE`
- **THEN** журнал сервиса SHALL содержать запись уровня warn с идентификатором bundle, классом исключения, HTTP-статусом и кодом ошибки хранилища, если они известны
- **AND** запись MUST NOT содержать credentials
