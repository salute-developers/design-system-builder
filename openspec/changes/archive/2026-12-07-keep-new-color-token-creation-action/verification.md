# Проверка изменения

Дата: 7 декабря 2026 года. Ветка: `feature/journal-ui-flow`.
Основа текущего изменения: `dfecb122`.

## Целевые тесты

Команда из `backend-kt/ds-service`:

```bash
./gradlew :runtime:integrationTest --tests 'com.dsbuilder.ds.app.ColorTokenCreationJournalPostgresIntegrationTest' :runtime:spotlessApply :core:detekt :feature-themes:detekt :feature-tokens:detekt :runtime:detekt --console=plain
```

Результат: exit 0, BUILD SUCCESSFUL, семь тестов, ноль ошибок, отказов и пропусков. Выполнение PostgreSQL/HTTP-сценариев — 67,931 секунды. PostgreSQL изолирован через существующую тестовую инфраструктуру.

Подтверждены поздние значения, состояния, описание, конкурентные правки платформ, устаревший отпечаток, отмена с незагруженными подробностями и повтором ключа, граница публикации, новый ID при повторном создании, внешняя зависимость и полный откат ошибочного сохранения, сортировка соседних определений, незарегистрированные старые определения, обычный смешанный пакет и отдельное добавление состояния к смешанному семейству.

Первый запуск: четыре успешных теста из шести; исправлены две ошибки тестовых фикстур (не было соседнего токена; не выбран Core для публикации компонентной фикстуры). Первая команда ошибочно использовала задачу `test`, исключающую интеграционную категорию; фактический запуск выполнен через `integrationTest`.

## OpenSpec

```bash
openspec validate keep-new-color-token-creation-action --type change --strict --no-interactive
```

Результат: exit 0, Change валиден.

## Независимое ревью

Первая итерация обнаружила P2: добавление состояния к семейству с разными историями создания могло разделить определения и значения между действиями. Наследование теперь разрешается только после проверки общего создания всего исходного семейства; новая регрессия прошла.

Повторное свежее независимое ревью: блокирующих замечаний нет. Reviewer проверил итоговый код и новую регрессию смешанного семейства, файлы не менял.

## Тесты миграций

После добавления V36 обновлены фиксированные количества миграций и записей истории в четырёх тестовых классах; проверки предметных данных и отката не изменены. Дополнительное независимое ревью подтвердило границы: чистая БД — 36, после V1 — 35, после V6 — 30, после V25 — 11.

```bash
./gradlew :runtime:integrationTest --tests 'com.dsbuilder.ds.app.CoreReleaseMigrationPostgresIntegrationTest' --tests 'com.dsbuilder.ds.app.FlywayPostgresIntegrationTest' --tests 'com.dsbuilder.ds.app.FlywayAdoptionIntegrationTest' --tests 'com.dsbuilder.ds.app.PaletteRevisionMigrationPostgresIntegrationTest' :runtime:spotlessCheck --console=plain
```

Результат: exit 0, BUILD SUCCESSFUL, шесть тестов, ноль ошибок и пропусков; 39 секунд.

## Общий интеграционный прогон и исправления фикстур

Стандартный `./gradlew build --console=plain` выполнил 364 интеграционных теста (360 в runtime и четыре в feature-components). Три старые проверки завершились ошибкой:

- В JournalActionListPostgresIntegrationTest ожидалось четыре действия всего вместо четырёх цветов и создания темы: проверяются отдельно `sources.colors = 4` и `total = 5`.
- В VersionedJournalPublicationPostgresIntegrationTest ручная фикстура начальных значений темы не сохраняла `token_value_creation_baselines`. Добавлена точная основа того же начального значения; политика production-кода не менялась.
- В TenantPaletteHttpPostgresIntegrationTest сравнивались списки значений в порядке ответа. Разбор XML показал полное равенство строк по ID, включая значения и временные метки; сравнение теперь сортирует по устойчивому ID.

Все три исправленных сценария повторены отдельным запуском `:runtime:integrationTest` с точными фильтрами методов. Результат: exit 0, три теста, ноль ошибок и пропусков, 1 минута 23 секунды. Одновременно прошли runtime Spotless и Detekt. Дополнительное read-only ревью подтвердило сохранение предметных проверок.

После общего прогона production-код не менялся. Остальные 361 интеграционный тест прошли в общем прогоне; весь набор повторно после правок только тестовых фикстур не запускался.

## Сборка

После успешных повторов исправленных интеграционных сценариев:

```bash
cd backend-kt/ds-service
./gradlew build -x :runtime:integrationTest --console=plain
```

Результат: exit 0, BUILD SUCCESSFUL, 24 секунды. Все артефакты ds-service, модульные тесты, Detekt и Spotless прошли. Проверено 458 модульных тестов без ошибок. Длительный runtime-интеграционный набор исключён только из заключительной сборки: он проверен отдельно, с повтором всех трёх исправленных сценариев, как описано выше. FAST/FULL не запускались по прямому указанию пользователя.

## Границы результата

Другие сервисы backend, `frontend-kt` и `js` в этом изменении не менялись и не пересобирались. Отложенные проверки прошлых исправлений ветки не объявляются автоматически закрытыми: результаты общего прогона ds-service будут записаны отдельно. Коммиты, push и изменение PR не выполнялись.

## Архивирование и канонические спецификации

Change архивирован в `2026-12-07-keep-new-color-token-creation-action`. Синхронизированы одно новое требование и уточнение одного действующего требования `design-system-change-journal`. Канонические спецификации: `openspec validate --specs --strict --no-interactive` — 132 успешно, ноль ошибок. Все задачи отмечены выполненными.

При архивировании CLI выдал неблокирующее предупреждение об английских заголовках proposal: документ использует русский язык по `openspec/config.yaml`. Предупреждение об одной незавершённой задаче относилось к самому архивированию; после выполнения задача закрыта.

## После ребейса на актуальный dev

База: `origin/dev` = `0f98340ec0eae6d13389e0250f072a5632233342`. На dev перенесены три коммита журнала; старые фичи, уже включённые в dev под другими SHA, повторно не применялись. Незакоммиченная реализация восстановлена из stash `ec43321dc3ff895f4cdf241eb2e7adc46fdb7661`; резервная копия сохранена.

В dev заняты номера 34–36 (V35 отсутствует). Миграции журнала получили номера V37/V38, связь создания — V39. Всего 38 миграций; тестовые ожидания обновлены по фактическому составу. Существующие миграции dev не менялись. OpenAPI содержит 224 операции; сохранены и контракт серверного импорта из dev, и новые маршруты журнала.

Пользователь разрешил FAST, FULL и независимое ревью после ребейса. Старые результаты выше относятся к исходнику до ребейса; новые результаты будут записаны отдельно.


### FAST

`tools/verify fast --base origin/dev --change keep-new-color-token-creation-action` — exit 1, включая повтор после окончательного исправления пагинации. Protected-path policy прошла, канонические спецификации: 141 успешно, 0 ошибок. Backend Strictacode остановил gate до сборок и тестов: score 42 против baseline 41, density 7.97 против 7.90. Чистый экспорт origin/dev независимо проанализирован: score 42, density 7.90. Следовательно, отклонение score уже есть в dev, а дополнительные 0.07 density относятся к ветке журнала. Baseline и политика не менялись.

### FULL

`tools/verify full --base origin/dev --change keep-new-color-token-creation-action` — exit 1, в том числе повтор на окончательном исходнике; та же остановка backend Strictacode до Gradle/npm-сборок и тестов. FULL не объявляется пройденным.

Отдельные preflight остальных затронутых контуров прошли: frontend Kotlin — score 43, density 9.81; JavaScript client — 51/12.47; JavaScript CLI — 37/17.51. Для JS восстановлены зависимости через npm ci --ignore-scripts; package/lock-файлы не менялись.

### Review

Первое свежее ревью после ребейса обнаружило две P2: разные часы групп на первой странице и в продолжении, а также проверку курсора по произвольному участнику группы. Исправлено единым journal_actions.changed_at с backfill, индексом и обновлением при изменениях принадлежности. Добавлены два HTTP-сценария позднего изменения старого создания и проверка backfill.

Повторное свежее read-only ревью итогового diff: блокирующих замечаний нет. Дополнительно проверена адаптация новых JournalAction*/ColorTokenCreation тестов к partialCatalogModule из dev: production Compose initializer не изменён, PostgreSQL и журнал остаются настоящими, предметные assertions сохранены.

### Целевые проверки после ребейса

`./gradlew :runtime:integrationTest --tests 'com.dsbuilder.ds.app.ColorTokenCreationJournalPostgresIntegrationTest' --tests 'com.dsbuilder.ds.app.JournalActionMembershipPostgresIntegrationTest' :feature-themes:spotlessCheck :feature-design-systems:spotlessCheck :runtime:spotlessCheck --console=plain` — exit 0, BUILD SUCCESSFUL, 10 тестов, 0 ошибок/пропусков (1m31s).

Коммиты реализации и push не выполнялись. Резервный stash сохранён. FAST/FULL остаются непройденными; самостоятельные тесты и сборки не подменяют эти gates.


Расширенный прогон после ребейса: `:runtime:integrationTest` с фильтрами JournalAction*, ColorTokenCreationJournal*, Flyway*, CoreReleaseMigration* и PaletteRevisionMigration* — exit 0, BUILD SUCCESSFUL, 30 тестов, 0 ошибок/пропусков (6m7s). Включены 100 тысяч участников группы, атомарный откат, конкуренция, списки и миграции.

Сборка обнаружила CyclomaticComplexMethod в actions (17; затем 15 при пороге 15). Расчёт ID токенов и применение времени групп с сортировкой выделены в две private-функции без изменения алгоритма. Supplemental read-only review обоих извлечений: blocking findings нет. Повторный `./gradlew :feature-design-systems:spotlessApply build -x :runtime:integrationTest --console=plain` — exit 0, BUILD SUCCESSFUL; Detekt, Spotless, модульные тесты (482, 0 ошибок/пропусков) и артефакты ds-service прошли. Runtime integration проверяется отдельными командами; эта сборка не является FULL всего монорепозитория.

Последний повтор после извлечения функций: `:runtime:integrationTest` с фильтрами ColorTokenCreationJournalPostgresIntegrationTest и JournalActionListPostgresIntegrationTest — exit 0, BUILD SUCCESSFUL, 15 тестов, 0 ошибок/пропусков. Повторные FAST и FULL на этом же исходнике завершились exit 1 из-за score42/41 и density7.97/7.90. `git diff --check` прошёл, конфликтных маркеров нет; merge-base HEAD origin/dev равен 0f98340ec0eae6d13389e0250f072a5632233342.

## Исправление Strictacode по запросу пользователя

Начальное отклонение score42/density7.97 устранено рефакторингом production-кода. Baseline, пороги, конфигурация анализатора и protected-проверки не менялись. Прикладные проверки доступа используют существующий valueOr с ранним возвратом того же Failure; выбор ModelReadTarget вынесен в ResourceReadTransactions без изменения контекста и делегата транзакции. Чистые функции и закрытые модели ColorJournalValuePresenter перенесены на уровень файла; транзакционный ключ кеша остаётся единым. Регистрация связи создания выполняется stateless-функциями вместо объекта без состояния. Попытка объединить JSON-разбор журнала исключена из итогового diff, чтобы точно сохранить обработку служебных значений.

### Strictacode

`tools/strictacode compare backend backend-kt` — exit 0. Итог: score41 (baseline41), density7.88 (7.90), RP59 (59), OP41 (41). Все четыре preflight в полном FAST также прошли.

### FAST

`tools/verify fast --base origin/dev --change keep-new-color-token-creation-action` — exit 0 на окончательном исходнике (лог /tmp/journal-quality-fast-final.log). Проверены backend Kotlin, frontend Kotlin и JavaScript: Gradle verifyFast, web build, CLI typecheck/tests и сборка/тесты Figma-плагина. Первый проход после рефакторинга остановился на отсутствии локальных зависимостей web-клиента/CLI; выполнен npm ci --ignore-scripts по существующим lock-файлам, package/lock не менялись. Проверки SQL/JSON семантики и protected paths не ослаблялись.

### Review и FULL

Свежее независимое read-only ревью итогового рефакторинга завершено: blocking findings нет. Reviewer проверил эквивалентность control flow, порядок валидации/прав, границы транзакций, selected context, SQL и кеш; сверил 1185 файлов snapshot и подтвердил отсутствие изменений вне изолированного patch. FULL запущен после успешного FAST и review.

Первый FULL после зелёного FAST снова остановился на score42: повторный процесс анализатора дал пограничное округление OP для того же кода (density7.88 неизменна). Этот запуск не считается успешным. Дополнительно сокращена связанность двух stateless-адаптеров отмены: ExposedLiteralValueBatchReverter и PaletteRevertDependencyValidator сохраняют портовые методы, их закрытые helper-функции и модели находятся на уровне файла. Алгоритмы блокировок, savepoint, SQL, сравнение снимков и проверки зависимостей не менялись. feature-themes:check и Spotless прошли; повторные FAST/Review/FULL выполняются на этом дополнении.

Повторный полный FAST на окончательном исходнике с двумя stateless-адаптерами — exit 0 (/tmp/journal-quality-fast-final.log). Новое свежее независимое review итогового patch: blocking findings нет; отдельно сверены SQL/параметры, порядок блокировок, повторный snapshot, validate, savepoint/rollback/release, SQLState и кеширование null-снимков палитры. Reviewer сверил 1185 snapshot-файлов: 53 изменённых production-файла входят в изолированный patch; дополнительно добавлен ResourceReadTransactions.kt. Тесты, baseline/config и protected paths рефакторингом не менялись.

Во время повторного frontend preflight обнаружен медленный обход игнорируемых build-каталогов сторонним Strictacode. Для завершения анализа 35 проверенных git-ignored каталогов результатов сборки временно перенесены в /tmp и автоматически восстановлены перед Gradle-проверками. Исходники и конфигурация анализатора не менялись, проверки не исключались. Тот же обратимый перенос выполняется в заключительном FULL; локальная обёртка /tmp/journal-run-full-with-artifacts.py запускает неизменённый tools/verify full и возвращает его exit code.

### Адаптация исторической миграционной фикстуры

FULL прошёл все Strictacode preflight и дошёл до runtime integration. CanonicalTokenValueMigrationPostgresIntegrationTest обнаружил обращение современного ExposedDraftChangeRepository к схеме V25: таблица journal_actions появляется только в V37. Прогон с этой подтверждённой ошибкой остановлен (exit130; лог /tmp/journal-quality-full-canonical-failure.log); он не объявляется полным успешным результатом.

Исправлен только тест: перед V26 предметные отличия получаются теми же populated handlers и themeDraftChangePolicy, без обращения к ещё не существующим метаданным пакетного журнала. После миграции по-прежнему проверяются текущий репозиторий/API, совпадение ID и changedPaths, параметрическая/полная отмена и публикация. Проверки данных, metadata, trigger modes и уведомлений сохранены. Production-код для поддержки устаревшей схемы не менялся.

`./gradlew :runtime:spotlessApply :runtime:integrationTest --tests 'com.dsbuilder.ds.app.CanonicalTokenValueMigrationPostgresIntegrationTest' :runtime:spotlessCheck --console=plain` — exit0, BUILD SUCCESSFUL, 3 теста, 0 failures/errors/skips (12s). Итоговые FAST/Review/FULL после этой тестовой правки выполняются повторно; локальная обёртка /tmp/journal-run-verification-with-artifacts.py вызывает неизменённый tools/verify выбранного режима и возвращает его реальный exit code.

После адаптации фикстуры полный FAST окончательного исходника — exit0. Свежее независимое read-only ревью только этой тестовой правки подтвердило эквивалентность populated-index, границ 2/1, theme visibility policy, ID и changedPaths; assertions metadata/triggers/notifications/rollback/API/revert/publication не ослаблены. Blocking findings нет. Заключительный FULL запущен повторно.

### Адаптация трёх новых фикстур палитры к dev

Полный runtime-набор завершился: 373 теста, 3 failures, 0 errors/skips; остальные 370 прошли. Три новых сценария TenantPaletteHttpPostgresIntegrationTest падали до предметных assertions на создании ДС с COMPOSE_SEED_CORE_UNAVAILABLE. Переведены только их bootstrap-вызовы module на partialCatalogModule из dev, как у четырёх прежних соседних тестов; production Compose initializer не менялся.

`./gradlew :runtime:integrationTest` с тремя точными фильтрами методов (повторная ручная ступень, удаление опубликованной растяжки и отмена удаления пользовательской группы) и `:runtime:spotlessCheck` — exit0, BUILD SUCCESSFUL, 3 теста, 0 failures/errors/skips (1m40s). Supplemental read-only review подтвердило неизменные assertions и реальные PostgreSQL/HTTP/journal/publication/revert. XML исходного прогона сохранён в /tmp/journal-quality-runtime-before-palette-fix; лог gate с ошибками — /tmp/journal-quality-full-palette-failure.log. Предыдущий FULL не объявляется успешным; итоговый gate после bootstrap-адаптации будет выполнен повторно. Независимый frontend verifyFull выполняется параллельно для ранней проверки native/Node/package задач.

### Frontend FULL — самостоятельный прогон

`cd frontend-kt && ./gradlew verifyFull --console=plain` — exit0, BUILD SUCCESSFUL, 16m39s; 1297 задач (825 executed, 25 from cache, 447 up-to-date). Выполнены настроенные native/Node/JVM integration и CLI/package/MCP проверки. Штатные onlyIf-пропуски неподдерживаемых host-target/browser задач сохранены; конфигурация проверок не менялась. Лог /tmp/journal-quality-frontend-full.log. Backend verifyFull на окончательных фикстурах выполняется параллельно; самостоятельные прогоны не подменяют итоговый tools/verify gate.

Локальная Git metadata dsbuilderBase ветки синхронизирована с origin/dev после ребейса; upstream feature-ветки не менялся.

### Backend FULL — самостоятельный прогон окончательного исходника

`cd backend-kt && ./gradlew verifyFull --console=plain` — exit0, BUILD SUCCESSFUL, 26m51s; 438 задач (3 executed, 435 up-to-date). Полный runtime integration: 373 теста, 0 failures/errors/skips. Все три адаптированные фикстуры палитры прошли в общем наборе; исходник production после прежних review не менялся. Лог /tmp/journal-quality-backend-full.log. Остальные части backend использовали корректные unchanged-input результаты предыдущих запусков. Заключительные общие tools/verify FAST и FULL выполняются после обоих самостоятельных зелёных FULL.

## Итог после исправления Strictacode и тестовых фикстур

- Общий FAST: `tools/verify fast --base origin/dev --change keep-new-color-token-creation-action` — exit0, PASS на окончательном исходнике; /tmp/journal-quality-fast-final.log.
- Общий FULL: `tools/verify full --base origin/dev --change keep-new-color-token-creation-action` — exit0, PASS на том же исходнике; /tmp/journal-quality-full-final.log. Команды вызваны локальной обратимой обёрткой для временного переноса исключительно git-ignored frontend artifacts во время анализа; все каталоги автоматически восстановлены до Gradle. Tools/config/baseline не изменялись.
- Backend Strictacode: score41, density7.88, RP59, OP41 против baseline41/7.90/59/41; все четыре contour preflight в обоих общих gates прошли.
- Backend standalone verifyFull: passed, 26m51s; полный runtime integration373 tests, 0 failures/errors/skips.
- Frontend standalone verifyFull: passed, 16m39s; native/Node/JVM/package/MCP проверки согласно конфигурации. Общий FULL повторно выполнил entrypoints и использовал допустимые unchanged-input результаты Gradle.
- Review: два свежих независимых review production-рефакторинга без blocking findings; свежее review исторической миграционной фикстуры и supplemental review трёх bootstrap-фикстур также без findings. Предметные assertions, production Compose initializer и protected checks не ослаблены.
- Canonical OpenSpec:141 passed, 0 failed внутри обоих общих gates; protected-path policy прошла.
- `git diff --check` прошёл. Реализация и рефакторинг оставлены незакоммиченными в feature/journal-ui-flow; commit/push/PR updates не выполнялись.


## Ребейс на актуальный dev — 8 декабря 2026 года

Готовая реализация и рефакторинг закоммичены, затем ветка перебазирована на
`origin/dev` (`8a6a70f33adee0c088c37bee5a81771c19e4a21a`). Новые миграции из dev
сохранены: миграции журнала перенумерованы в V43/V44/V45; всего 44 миграции.
Сохранены совместимый подбор Compose/Web Core и вынесенное в dev пакетное чтение
метаданных журнала; к нему добавлены actionId и время изменения группы.
В объединённом OpenAPI 226 операций; E2E-проверки отмены используют атомарное действие.

Предыдущие общие FAST/FULL относятся к исходнику до этого ребейса. После ребейса
выполняются целевые проверки конфликтных участков; общие FAST/FULL повторно не запускались.

### Целевые проверки после ребейса

- `:feature-design-systems:spotlessCheck :runtime:spotlessCheck :runtime:test --tests '*OpenApiDocumentResourceTest'` — passed; скомпилированы production-модули ds-service и runtime tests, 24 OpenAPI-теста без failures/errors/skips. Лог `/tmp/journal-rebase-dec8-backend.log` (дополнительные integration-фильтры в unit-задаче исключены категорией; их результат учитывается только в отдельном прогоне ниже).
- `:runtime:integrationTest` с фильтрами ColorTokenCreationJournal, JournalActionList, JournalActionMembership, DesignSystemCreationHttp, Flyway, FlywayAdoption, CoreReleaseMigration и PaletteRevisionMigration — passed, 3m27s; 25 PostgreSQL-тестов, 0 failures/errors/skips. Лог `/tmp/journal-rebase-dec8-integration.log`.
- `cd js/apps/client && npm run test:e2e:types` — passed; `/tmp/journal-rebase-dec8-e2e-types.log`. Браузерные E2E после ребейса не запускались.
- Свежее read-only review range-diff и разрешённых конфликтов — без blocking findings; полный upstream diff отдельно не проверялся.
- `git diff --check` — passed. Push не выполнялся.


## Исправление Strictacode и SQL-замера — 8 декабря 2026 года

После ребейса scoped-проверки обнаружили density `7.93` при baseline `7.90` и одно
падение SQL-counter теста component editor bundle: 96 вызовов против 98.
Изолированный повтор прошёл; глобальный счётчик включал также фоновую работу
нового worker создания ДС. Неуспешный FULL сохранён как история диагностики:
`/tmp/journal-dec8-backend-full.log`, 421 runtime-тест с одним падением;
`/tmp/journal-dec8-full-runtime-results` и `/tmp/journal-dec8-full-runtime-report`.

SQL-тест теперь использует уникальный HTTP correlationId через существующий
CallId/CallLogging MDC. Счётчик учитывает Exposed-вызовы измеряемого запроса,
отклоняет пустой замер и очищает регистрацию в `finally`. Строгое равенство числа
вызовов для одного и восьми сочетаний сохранено. Глобальный profiler сохраняет
прежнее поведение. Новый PostgreSQL regression test выполняет параллельно два SQL
в измеряемом контексте, три без correlationId и четыре с другим ID; ожидает ровно
два вызова в измеряемом запросе.

Strictacode исправлен упрощением повторяющейся обработки `DsResult` в
`feature-design-systems`: `valueOr` для защитных проверок, `mapSuccess` для
преобразования успешного ответа с метаданными, отдельное пакетное чтение origins.
Отказы, порядок авторизации и границы savepoint сохранены. `DsResultTest` проверяет
метаданные Success и передачу Failure без вызова преобразования.

### FAST

- Backend и web client Strictacode preflight — passed. Backend: density `7.90`, score `41`, RP `59`, OP `41`; все метрики на уровне неизменённого baseline.
- Backend: `./gradlew verifyFast` — passed, 1m8s, 366 tasks; `/tmp/journal-dec8-fixed-backend-fast.log`.
- Web client: сборка и 2037 unit-тестов в 209 файлах — passed; `/tmp/journal-dec8-fixed-web-fast.log`.
- Целевые проверки: `DsResultTest`, шесть component editor bundle сценариев и новый SQL-counter regression test — passed; `/tmp/journal-dec8-fix-focused.log`.
- Fresh read-only review текущего diff и новых файлов — без blocking findings; проверены отказы/метаданные, savepoint rollback, SQL origins и изоляция счётчика.

### FULL

- Backend и web client preflight — passed; `/tmp/journal-dec8-fixed-backend-full-preflight.log`, `/tmp/journal-dec8-fixed-web-full-preflight.log`.
- Backend: `./gradlew verifyFull` — passed, 31m17s, 438 tasks. Полный runtime: 422 теста, 0 failures/errors/skips, включая исходный SQL-counter тест и новый тест изоляции; `/tmp/journal-dec8-fixed-backend-full.log`.
- Полный runtime report: `/tmp/journal-dec8-fixed-full-runtime-report/index.html`; XML: `/tmp/journal-dec8-fixed-full-runtime-results`.
- Web client: повторный preflight, сборка и 2037 unit-тестов в 209 файлах — passed; `/tmp/journal-dec8-fixed-web-full.log`. Клиентская часть FAST/FULL в репозитории одинакова; CLI/Figma исключены по запросу.

Только исправление предложения в KDoc следовало за FAST; FULL повторил FAST
на окончательном исходнике. `frontend-kt`, JS CLI/Figma и browser E2E в этом прогоне
не выбраны. Policy, baseline и защищённые архитектурные тесты не менялись.
Пользователь разрешил коммит и обновление PR #207 после успешного FULL.
