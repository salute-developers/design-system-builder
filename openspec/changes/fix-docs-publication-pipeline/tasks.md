## 1. Сервис документации: хранилище и статус задания

- [x] 1.1 Добавить `requestChecksumCalculation(WHEN_REQUIRED)` и `responseChecksumValidation(WHEN_REQUIRED)` в `createS3ClientBuilder` (`runtime/.../Application.kt`) с комментарием о SberCloud OBS
- [x] 1.2 Тест runtime: `PutObject` клиента документации уходит без `x-amz-trailer` и `x-amz-sdk-checksum-algorithm` (контроль: без настройки тест падает)
- [x] 1.3 Журналировать причину отказа записи в `S3RawBundleStorage` (warn, `bundleId`, класс исключения, HTTP-статус и код ошибки S3) без сообщения исключения, ключа объекта и секрета; тест с журналом logback и S3-заглушкой
- [x] 1.4 Добавить в `IngestionJobStatusDto` поля `publicationId` (только при `published`) и `failure {code, message, retryable}` (кроме `published`), читать их из `ingestion_jobs` в `ExposedPublicationReadRepository`; описать схему ответа в `openapi/documentation.yaml`
- [x] 1.5 Случаи статуса в `ExposedPublicationReadRepositoryIntegrationTest`: опубликованное задание с `publicationId` и без `failure` после повтора; отклонённое с `failure` и без `publicationId`; задание без отказа

## 2. Сервис документации: проверка и привязки

- [x] 2.1 `DeepDocumentationValidator`: разрешать ссылку без расширения через `<путь>.md` с повторной проверкой границы bundle; неразрешённая ссылка — warning `MISSING_LOCAL_LINK`, картинка — по-прежнему error `MISSING_LOCAL_ASSET`
- [x] 2.2 Тесты валидатора: `../focus` → `focus.md` без диагностики; отсутствующие `cli.md`/`mcp` — warnings и публикация не блокируется; отсутствующая картинка — error; ссылка без расширения за пределы bundle — `UNSAFE_LOCAL_REFERENCE`
- [x] 2.3 Добавить цель ссылки в сообщение `MISSING_LOCAL_LINK` и проверку в тесте
- [x] 2.4 `ComponentInfoJsonAdapter`: принимать вариацию с пустым `name`
- [x] 2.5 Тест адаптера на данных SwiftUI с `{"name": "", "reference": "NavigationBarMainPage"}`: вариация в payload, термина `variation` и пустых терминов нет, термин `reference` есть
- [x] 2.6 Тесты приёма и извлечения архива с PAX-заголовком длинного пути (`TarGzipBundleArchiveInspector`, `SafeTarGzipBundleExtractor`): entry получает полный путь, сам заголовок не считается entry

## 3. Сервис документации: журнал обработки

- [x] 3.1 Добавить `jobId` в варианты `ProcessingRunResult`, кроме `Idle` (для повтора — номер попытки); обновить `ProcessDocumentationJobUseCase` и `ProcessDocumentationJobUseCaseTest`
- [x] 3.2 Журналировать результат в `launchDocumentationWorkers`: info для публикации, warn для повтора и отказа; тест `DocumentationProcessingLogTest` с журналом logback
- [x] 3.3 `failExhaustedJobs`: `RETURNING id` и warn по каждому заданию с исчерпанными попытками в `ExposedProcessingJobStore`; случай в `ExposedProcessingJobStoreIntegrationTest`

## 4. CLI: упаковка и версия

- [x] 4.1 `DocsTarWriter`: для путей, не помещающихся в USTAR, писать PAX-заголовок `typeflag 'x'` с записью `path`; короткие пути — без изменений
- [x] 4.2 Тесты writer (`DocsTarWriterTest`): имя файла 107 байт читается разбором заголовков с полным путём; разделяемый длинный путь идёт без PAX; короткие пути без заголовков `x`; длина записи PAX на границе разрядов
- [x] 4.3 `DocsGenerateUseCase`: версия из `meta/platform-context.json` и `--artifact-version` (пустая = нет); расхождение и отсутствие — ошибка до записи `docs.json`; удалить заглушку `designSystemVersion()` из `DocsProjectContextReader` и `DocsProjectContextAdapter`
- [x] 4.4 `DocsGenerationSource.designOption()`: не считать `--artifact-version` опцией только для `design`
- [x] 4.5 Новые тесты сценария сборки: Compose с `--artifact-version`, расхождение версий, отсутствие версии, пустая опция, React с версией из дерева, дизайн без версии — ошибка агрегатора, готовое дерево дизайна с версией — без опции
- [x] 4.7 Передать `--artifact-version` платформенному инструменту (`DelegateInvocation.artifactVersion`, `IosCliDelegate`), отклонять явный `0.0.0`, проверять длину пути до упаковки и строить служебное имя PAX из ASCII; тесты `IosCliDelegateTest`, `DocsGeneratePlatformStepTest`, `DocsGenerateUseCaseTest`, `DocsTarWriterTest`
- [x] 4.6 Обновить существующие тесты: `DocsGenerateUseCaseTest` (фолбэк `0.0.0`), `DocsGeneratePlatformStepTest` (сценарии без версии), `PlatformCommandsCliTest.docsGenerateRejectsDesignOptionsForCompose`

## 5. CLI: ожидание результата публикации

- [x] 5.1 Порт `DocsJobStatusReader` и модели статуса в application `feature-docs`; HTTP-реализация `GET /api/projects/{projectId}/documentation/ingestion-jobs/{jobId}` в data с `ignoreUnknownKeys`
- [x] 5.2 `DocsPublishUseCase`: опрос каждые 2 с через `withTimeoutOrNull` до `published`/`failed`/тайм-аута; `401`/`403`/`404`/сеть до первого успешного ответа → `StatusUnavailable`; `429`/`5xx`/неразбираемое тело → следующая попытка
- [x] 5.3 `DocsPublishCliCommand`: опции `--no-wait` и `--wait-timeout <секунды>` (по умолчанию 600), вывод итогов и коды выхода по спецификации
- [x] 5.4 Новые тесты сценария публикации и HTTP-чтения статуса на виртуальном времени: опубликовано с предупреждениями, отказ с диагностикой, тайм-аут, `403`, временный `503` и `429`, `--no-wait` без запроса статуса
- [x] 5.5 Обновить существующие тесты `docs publish` в `DsBuilderCliTest` и `DocsPublishUseCaseTest`: фейковый runtime отвечает на GET статуса или тесты передают `--no-wait`
- [x] 5.6 Обновить `frontend-kt/cli/USAGE.md` и справку команд: `--artifact-version` для всех платформ, `--no-wait`, `--wait-timeout`, изменение поведения для CI

## 6. Проверка

- [x] 6.1 `openspec validate fix-docs-publication-pipeline --strict` и `openspec validate add-design-docs-aggregation --strict`
- [x] 6.2 Бэкенд: `JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew verifyFast` в `backend-kt` и интеграционные тесты `documentation-service` (`integrationTest` с тем же `JAVA_TOOL_OPTIONS`)
- [x] 6.3 CLI: `./gradlew build` в `frontend-kt` (общий код, JVM и macOS-таргеты `feature-docs` и `cli`)
- [x] 6.4 Собрать CLI и выполнить `docs generate --no-aggregate --artifact-version <версия>` на сохранённых деревьях SDDS Serv Compose, View и SwiftUI: архивы созданы, `tar -tzf` показывает длинный путь скриншота полностью, `TarGzipBundleArchiveInspectorTest` с `-Ddocumentation.realBundle=<архив Compose>` проходит
- [x] 6.5 Проверить перенос хотфикса на `dev`: те же изменения на ветке от `dev` проходят проверки 6.2–6.3 (в `dev` хотфикс попадёт ребейзом на `master`)
- [ ] 6.6 [внешняя проверка] После выкладки бэкенда на dev опубликовать SDDS Serv для Compose, View и SwiftUI новой сборкой CLI: каждая команда завершается «опубликовано» с `publicationId`, `documentation_publications_list` через MCP показывает все пять платформ с ненулевыми версиями
