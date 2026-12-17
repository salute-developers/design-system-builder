## Контекст

В декабре 2026 года документацию SDDS Serv впервые прогнали через `dsbuilder docs generate`/`docs publish` на dev-стенде. До этого конвейер проверяли только на локальном MinIO и тестовых деревьях. Результаты:

| Платформа | Что произошло | Где причина |
|---|---|---|
| React, дизайн | опубликованы | — |
| Compose | CLI упал при упаковке: `assets/screenshots/com_sdds_compose_uikit_fixtures_samples_navigationbar_NavigationBar_BottomTextAndContentMultiplyActions.png`, имя файла 107 байт | `DocsTarWriter` пишет только USTAR: имя после последнего `/` не может превышать 100 байт |
| View | задание `failed`, `MISSING_LOCAL_LINK` | 10 из 12 ссылок записаны в стиле Docusaurus без `.md` (`../focus` → `focus.md`), 2 ведут на страницы, которых в выгрузке нет (`cli.md`, `mcp.md`) |
| SwiftUI | задание `failed`, `INVALID_STRUCTURED_ARTIFACT` | у `NavigationBarMainPage`/`NavigationBarInternalPage` базовая вариация с `name: ""`, а `ComponentInfoJsonAdapter` требует непустые имена |
| SwiftUI, View | версия `0.0.0` | инструмент Android не пишет `meta/platform-context.json`, и `DocsProjectContextAdapter.designSystemVersion()` подставляет заглушку; `dsbuilder-ios` пишет `0.0.0` сам — это значение по умолчанию его `--artifact-version`, которую делегат не передаёт |
| все | первая запись падала `STORAGE_UNAVAILABLE` | AWS SDK ≥ 2.30 по умолчанию шлёт `aws-chunked` с CRC32-суммой в trailer, SberCloud OBS это отклоняет; на dev обошли переменными `AWS_*_CHECKSUM_*` |

Отдельно: `docs publish` печатает только «accepted», сервис не пишет в журнал исход обработки и причину отказа хранилища. Каждую из проблем выше пришлось искать SQL-запросом к базе стенда.

## Цели / Вне целей

**Цели:**
- опубликовать все пять платформ SDDS Serv без правок в репозиториях plasma;
- убрать зависимость стендов от переменных AWS SDK;
- сделать результат публикации видимым из CLI и журнала сервиса.

**Вне целей:**
- исправление данных в plasma: ссылки `cli.md`/`mcp.md` и пустые имена вариаций NavigationBar. Это отдельное сообщение командам plasma.
- автоматическое чтение версии из Gradle/Xcode-проектов: версию передаёт тот, кто публикует;
- идемпотентность загрузки при игнорировании `If-None-Match` в OBS;
- переписывание ссылок без `.md` в итоговых страницах.

## Решения

### 1. Длинные пути — PAX-заголовок в `DocsTarWriter`

Перед упаковкой CLI проверяет, что каждый путь не длиннее 255 байт UTF-8 — лимита `ArchiveLimits.maxPathBytes` сервиса по умолчанию; иначе сервис отклонил бы архив кодом `UNSAFE_ARCHIVE_PATH`, не называя путь. Служебное имя PAX-заголовка строится только из ASCII, чтобы обрезка не оставляла неполный UTF-8 символ. Если путь не помещается в USTAR (`name` ≤ 100 байт, `prefix` ≤ 155 байт, разрез по `/`), перед файлом пишется entry с `typeflag 'x'`, именем `PaxHeaders/<усечённое имя>` и записью `<длина> path=<полный путь>\n`. В USTAR-полях основного заголовка остаётся усечённое имя. Короткие пути пишутся как раньше: архивы без длинных путей не меняются побайтно.

Сервер читает архив через `commons-compress` `TarArchiveInputStream`. Он сам применяет PAX-заголовки и отдаёт entry уже с полным путём, поэтому проверки безопасности путей в `TarGzipBundleArchiveInspector` и `SafeTarGzipBundleExtractor` работают без изменений. Сервер в этой части не меняется, нужен только тест на архив с PAX.

Рассмотренные альтернативы:
- GNU `././@LongLink` работает так же, но PAX — стандарт POSIX;
- укорачивать или хешировать имена скриншотов в CLI нельзя: имена используются ссылками markdown;
- переименовывать скриншоты в plasma-android значит переносить ограничение нашего writer на чужие данные.

### 2. Ссылки: `<путь>.md` и предупреждение вместо отказа

`DeepDocumentationValidator.validateLocalReference` проверяет ссылки так:
1. если точного файла нет, пробует тот же путь с `.md`, только для ссылок (не для картинок) и только когда у последнего сегмента нет расширения;
2. проверка выхода за пределы bundle повторяется для итогового пути;
3. ссылка со схемой URI, кроме `http`, `https` и `mailto` (`ftp://user:password@host`, `file:///...`), не разрешается как путь и даёт `warning UNSUPPORTED_LINK_SCHEME` без цели в сообщении: в таком URI бывают учётные данные и локальные пути, а сообщение сохраняется в базе, отдаётся API и печатается `docs publish`;
4. неразрешённая ссылка сохраняется как `warning MISSING_LOCAL_LINK`, в сообщение добавляется цель ссылки, чтобы две битые ссылки одной страницы различались. Ссылка на каталог (`../button/`) отдельно не разрешается и при отсутствии файла тоже даёт предупреждение;
5. неразрешённая картинка остаётся `error MISSING_LOCAL_ASSET`: картинка без файла — дефект содержимого, а не навигации.

Текст страниц не переписывается: ссылки и раньше отдавались потребителям как есть. Разрешение `.md` нужно, чтобы не засорять диагностику предупреждениями о рабочих ссылках.

Рассмотренные альтернативы:
- переписывать ссылки в CLI при сборке View/Compose: у дизайна это уже делается, но сервер всё равно должен принимать документацию, собранную вне нашего CLI;
- отключить проверку ссылок совсем: тогда пропадёт сигнал о реально битых ссылках.

### 3. Базовая вариация без имени

В `ComponentInfoJsonAdapter` удаляется требование `variations.all { it.name.isNotBlank() }`. Вариация с пустым именем остаётся в payload, термин `variation` по пустому имени не создаётся: `lookupTerms` уже отбрасывает значения, которые `CanonicalLexicalNormalizer` нормализует в `null`. Это поведение закрепляется тестом. Термины `reference` создаются как обычно. Проекция `CodeBindingProjection` фильтрует вариации по именам из запроса, поэтому пустое имя ни с чем не совпадёт и ничего не ломает.

Альтернатива — подставлять имя `default`. Отказались: это выдуманное значение, которого нет в источнике, и его начнут искать.

### 4. S3-клиент с `WHEN_REQUIRED`

В `createS3ClientBuilder` (`runtime/.../Application.kt`) добавляются `requestChecksumCalculation(WHEN_REQUIRED)` и `responseChecksumValidation(WHEN_REQUIRED)`, как в `ComposePreviewPluginConfiguration`. Клиент общий для raw bundle, объектов публикации и чтения ассетов, и монолит `backend-kt/app` получает его через `createDocumentationRuntime`. Переменные `AWS_*_CHECKSUM_*` на dev после выкладки можно убрать, но и оставлять их безопасно.

Альтернатива — оставить настройку на переменных окружения. Отказались: прод уже требует ручной настройки, и забытая переменная снова даёт «немой» 503.

### 5. Наблюдаемость

- **Отказ хранилища при приёме.** Журнал пишет адаптер `S3RawBundleStorage` (data): только он знает об AWS SDK. Запись уровня warn содержит `bundleId`, класс исключения, а для `AwsServiceException` — HTTP-статус и `awsErrorDetails().errorCode()`. Сообщение исключения и ключ объекта в журнал не попадают: в них бывают адрес хранилища и префикс. После записи исключение пробрасывается дальше, поэтому сценарий приёма и ответ клиенту `STORAGE_UNAVAILABLE` не меняются.
- **Исход обработки.** `ProcessingRunResult` получает `jobId` во всех вариантах, кроме `Idle`. `launchDocumentationWorkers` (runtime) пишет info или warn по результату. Сценарий обработки остаётся без зависимостей от журналирования.
- **Исчерпанные попытки.** Задания, исчерпавшие попытки, переводит в `failed` SQL-запрос `failExhaustedJobs` в `ExposedProcessingJobStore`, без `ProcessingRunResult`. Запрос получает `RETURNING id`, и хранилище (data) пишет warn по каждому такому заданию.
- **Статус задания.** `IngestionJobStatusDto` получает необязательные поля, колонки для них уже есть в схеме:
  - `publicationId` — только при `status = published`. Идентификатор кандидата резервируется при захвате задания (`COALESCE(publication_id, gen_random_uuid())`) и есть у заданий в работе и у отклонённых, а показывать его до публикации нельзя.
  - `failure: {code, message, retryable}` — для любого статуса, кроме `published`. Поля `failure_*` остаются после повтора, а `publish` их не очищает. Не очищать их в базе — сознательный выбор: история последнего сбоя полезна при разборе, а чтение просто её не показывает.

  Схема ответа в `openapi/documentation.yaml` описывается явно, а не как `type: object`. Поля добавляются аддитивно.

### 6. Версия публикации в CLI

`DocsGenerateUseCase` выбирает версию так (пустой `--artifact-version` считается отсутствующим, а `0.0.0` из дерева — несообщённой версией: это значение по умолчанию опции `--artifact-version` у `dsbuilder-ios`, и наш делегат её не передаёт, поэтому дерево SwiftUI всегда содержит заглушку):
- `meta/platform-context.json` и `--artifact-version` совпадают или задано только одно из них → берётся это значение;
- значения расходятся → ошибка;
- нет ни того, ни другого → ошибка с подсказкой `--artifact-version`.

Явный `--artifact-version 0.0.0` отклоняется до платформенного шага. Заданная версия передаётся инструменту агрегации через новое поле `DelegateInvocation.artifactVersion` (`core-platform`): `IosCliDelegate` добавляет `--artifact-version` к `dsbuilder-ios docs aggregate`, и дерево SwiftUI получает ту же версию, что `manifest.json`; Gradle-делегат Android поле не использует. Проверка выполняется до записи `docs.json`. `designOption()` перестаёт считать `--artifact-version` опцией только для дизайна. Агрегатор дизайна по-прежнему требует её сам, потому что пишет версию в своё `platform-context.json`. Готовое дерево дизайна (`--docs-dir`, `--no-aggregate`) с версией в `platform-context.json` собирается без опции, как и раньше. Заглушка `designSystemVersion() = "0.0.0"` удаляется из порта.

Рассмотренные альтернативы:
- передавать версию Gradle-задачам агрегации Android: они `meta/platform-context.json` не пишут, версия в манифесте и так берётся из опции;
- читать `versionName` из Gradle: у plasma-android и plasma-ios разные места хранения версии, это отдельная задача.

**BREAKING:** сборки Compose, View и SwiftUI без версии перестают проходить. Ни один стенд не публиковал эти платформы до этого изменения. Существующие тесты, которые опираются на `0.0.0` или отказ `--artifact-version` для других платформ, обновляются.

### 7. Ожидание результата в `docs publish`

```mermaid
sequenceDiagram
    participant CLI as dsbuilder docs publish
    participant GW as Gateway
    participant DS as documentation-service
    CLI->>GW: POST /api/projects/{p}/documentation/bundles
    GW->>DS: приём, задание accepted
    DS-->>CLI: 202 {bundleId, jobId}
    loop каждые 2 с до --wait-timeout
        CLI->>GW: GET /api/projects/{p}/documentation/ingestion-jobs/{jobId}
        GW->>DS: статус задания
        DS-->>CLI: {status, publicationId?, failure?, diagnostics}
    end
    CLI-->>CLI: published → 0, failed → 1, тайм-аут → 1, статус недоступен → 0 с предупреждением
```

Запрос статуса идёт с тем же credential. Чтение требует `documentation:read`, а ключ проекта может иметь только `documentation:write`. Поэтому `401`/`403`/`404` и сетевой сбой до первого успешного ответа не превращают принятую публикацию в ошибку: CLI предупреждает и печатает `jobId`. Ответы `429`, `5xx` и тело, которое не удаётся разобрать, считаются промахом одной попытки, опрос продолжается до тайм-аута. Разбор статуса игнорирует неизвестные поля (`progress`, `currentStep` и будущие). Тайм-аут реализован через `withTimeoutOrNull` и `delay`, поэтому тесты идут на виртуальном времени `runTest`.

**BREAKING для CI:** раньше `docs publish` завершался с кодом 0 сразу после `202`. Теперь он ждёт до 600 с и возвращает 1 при отказе обработки или тайм-ауте. Чтобы сохранить старое поведение, в CI нужно передать `--no-wait`. Для CI добавлены `--no-wait` и `--wait-timeout <секунды>`.

Ожидание живёт в `feature-docs`:
- application: сценарий публикации и порт `DocsJobStatusReader`;
- data: HTTP-реализация рядом с `HttpDocsPublisher`, `delay` из корутин;
- presentation (`:cli`): опции и вывод итога.

## Программное проектирование

```kotlin
// frontend-kt/feature-docs — application
internal interface DocsJobStatusReader {
    suspend fun read(request: DocsJobStatusRequest): DocsJobStatusRead
}

internal data class DocsJobStatusRequest(
    val apiUrl: ProjectApiUrl,
    val credential: BackendCredential,
    val projectId: ProjectId,
    val jobId: String,
)

internal sealed interface DocsJobStatusRead {
    data class Read(val status: DocsJobStatus) : DocsJobStatusRead
    data class Unavailable(val httpStatus: Int?) : DocsJobStatusRead // 401/403/404/сеть
    data object TransientFailure : DocsJobStatusRead                 // 429/5xx/неразбираемое тело
}

public data class DocsJobStatus(
    val jobId: String,
    val status: String,
    val publicationId: String?,
    val failure: DocsJobFailure?,
    val diagnostics: List<DocsJobDiagnostic>,
)

public sealed interface DocsPublishResult {
    data class Accepted(val bundleId: String, val jobId: String, val status: String) : DocsPublishResult // --no-wait
    data class Published(val bundleId: String, val jobId: String, val status: DocsJobStatus) : DocsPublishResult
    data class ProcessingFailed(val bundleId: String, val status: DocsJobStatus) : DocsPublishResult
    data class StillProcessing(val bundleId: String, val jobId: String, val lastStatus: String?) : DocsPublishResult
    data class StatusUnavailable(val bundleId: String, val jobId: String) : DocsPublishResult
    data class Failed(val message: String) : DocsPublishResult
}

// backend-kt/documentation-service — feature-processing application
sealed interface ProcessingRunResult {
    data object Idle : ProcessingRunResult
    data class Published(val jobId: String, val publicationId: String) : ProcessingRunResult
    data class RetryScheduled(val jobId: String, val attempt: Int, val code: String) : ProcessingRunResult
    data class Failed(val jobId: String, val code: String) : ProcessingRunResult
    data class LeaseLost(val jobId: String) : ProcessingRunResult
}

// feature-publication application
data class IngestionJobStatusDto(
    /* существующие поля */
    val publicationId: String? = null,
    val failure: JobFailureDto? = null,
)
data class JobFailureDto(val code: String, val message: String, val retryable: Boolean)
```

Типы запроса (`ProjectApiUrl`, `BackendCredential`, `ProjectId`) берутся те же, что у `DocsUploadRequest`. `DocsPublishResult` использует только `DocsPublishCliCommand`, поэтому его расширение не затрагивает MCP и плагины IDE; вариант `Accepted` остаётся для `--no-wait`.

## Риски / Компромиссы

- [Предупреждения о битых ссылках никто не читает] → `docs publish` печатает их после публикации, и они остаются в статусе задания.
- [`.md`-разрешение прячет ссылку на каталог] → `.md` добавляется только к последнему сегменту без расширения; выход за пределы bundle проверяется после добавления.
- [Ключ проекта без `documentation:read` не видит результат] → CLI предупреждает и печатает `jobId`; при входе через сессию пользователя право чтения есть.
- [Тайм-аут на большой документации] → `--wait-timeout`; при тайм-ауте задание продолжает обрабатываться, повторно публиковать не нужно.
- [Ребейз `dev` на `master` после релиза] → в `documentation-service` ветки различаются четырьмя файлами (`Application.kt`, `DocumentationRuntime.kt`, тест, `gradle.properties`); конфликт возможен только в `Application.kt`, далеко от S3-клиента. Перенос на `dev` проверен: те же проверки проходят на ветке от `dev`.

## План выкладки

1. Влить хотфикс в `master`; `dev` получает его ребейзом на `master` после релиза. Пересобрать бэкенд dev и prod.
2. Опубликовать новую сборку CLI (`cli-release-delivery`) и предупредить владельцев CI с `docs publish`: ожидание включено по умолчанию, старое поведение — `--no-wait`.
3. На dev перепубликовать SDDS Serv для Compose, View и SwiftUI с `--artifact-version`, затем удалить с dev переменные `AWS_*_CHECKSUM_*` и проверить публикацию ещё раз.
4. На prod задать регион, path-style и префиксы `.../prod/documentation/{raw,published}` без переменных AWS SDK.

Откат — обычный откат образа бэкенда и версии CLI. Новые поля DTO необязательные, данные в базе не меняются.
