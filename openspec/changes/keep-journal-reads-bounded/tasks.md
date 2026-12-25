## 1. Пороги автоанализа

- [x] 1.1 Сверить, что номер `V57` свободен в `origin/dev`, и добавить `backend-kt/ds-service/runtime/src/main/resources/db/migration/V57__journal_table_analyze_thresholds.sql`. В миграции:
  - `SET LOCAL lock_timeout = '5s'`;
  - блок `DO` по `pg_class`/`pg_attribute` (`relkind = 'r'`, схема `public`, неудалённый столбец `design_system_id`);
  - `ALTER TABLE … SET (autovacuum_analyze_scale_factor = 0.002, autovacuum_analyze_threshold = 2000)` и `ANALYZE` таблиц от 64 страниц через `format('%I')`;
  - комментарий о выкатке.
- [x] 1.2 Интеграционный тест в `ds-service/runtime/src/test`: после всех миграций каждая таблица под тем же фильтром несёт оба параметра в `pg_class.reloptions` в пределах из спеки. Тест падает, если PostgreSQL из testcontainers недоступен.

## 2. Без скрытых повторов

- [x] 2.1 Передать `DatabaseConfig { defaultMaxAttempts = 1 }` в `Database.connect` в `core/data/PostgresDatabasePool.kt` и добавить `defaultMaxAttempts = 1` в `DatabaseConfig` `core/data/ExposedPublicationTransactionRunner.kt`.
- [x] 2.2 Тест: транзакция чтения с ошибкой SQL (`57014` или нарушение ограничения) выполняет тело ровно один раз.
- [x] 2.3 Тест: записывающая транзакция при `40001` по-прежнему повторяется собственным циклом `ExposedTransactionRunner` не больше `SERIALIZABLE_ATTEMPTS` раз; существующие тесты повторов проходят без изменений ожиданий.
- [x] 2.4 Добавить `23505` в повторяемые отказы записи `ExposedTransactionRunner` (гонка одновременного создания адреса, которую раньше покрывали повторы Exposed). Тест: запись при `23505` — 3 попытки, при `23503` — 1, чтение при `23505` — 1.

## 3. Лимит времени чтения журнала

- [x] 3.1 Добавить в `ds-service/core/src/main/kotlin/com/dsbuilder/ds/core/data/JournalReadLimits.kt` помощник `withJournalReadTimeout(timeout, block)` и константу `JOURNAL_READ_STATEMENT_TIMEOUT = "15s"` с KDoc на русском. Помощник:
  - запоминает `current_setting('statement_timeout')`;
  - ставит лимит через `set_config(…, true)`;
  - в `finally` возвращает прежнее значение, не скрывая исходную ошибку.
- [x] 3.2 Добавить в `ExposedDraftChangeRepository` параметр конструктора `journalReadTimeout` со значением по умолчанию. Обернуть в помощник `actionPage`, `actionPreviews`, `actionDetails`, `actions`, `actionSummary`, `summary`, `pageAndSummary`, `changedTokenIds`, `tokenTargets`. Не трогать `hasChanges`, `page`, `list` и `revert*`.
- [x] 3.3 Тест помощника: при `pg_sleep` дольше короткого лимита блок завершается `SQLException` с `57014`; после успешного блока `current_setting('statement_timeout')` в той же транзакции равен исходному.

## 4. Тесты маршрутов и путей записи

- [x] 4.1 Интеграционный тест репозитория с коротким лимитом: соседняя транзакция держит `LOCK TABLE token_value_revisions IN ACCESS EXCLUSIVE MODE`, и `actionSummary` завершается `SQLException` с `57014` раньше 3 с; после снятия блокировки тот же вызов через тот же пул проходит. Отображение отменённого чтения в `DsFailure.TechnicalFailure` (ответ `500 {"error":"Internal server error"}`) проверяется через `ExposedTransactionRunner.readOnly`.
- [x] 4.2 Интеграционный тест: после внутреннего чтения журнала (`actions`, его вызывает откат раздела; `hasChanges` публикации лимит не ставит вовсе) запросы той же транзакции видят исходный `statement_timeout`; то же для записывающей транзакции `ExposedTransactionRunner.required`.
- [x] 4.3 Интеграционный тест: после чтения журнала новая транзакция на том же соединении пула (пул размером 1) видит исходный `statement_timeout`.
- [x] 4.5 Добавить в `integrationTestApplication` параметр `journalStatistics`: перед запросом `/changes` после записей выполнять `ANALYZE` тестовой базы. Подключить его в тестах журнала, которые падали по лимиту на свежей базе (`JournalProjectionHttp`, `JournalActionList`, `JournalFeedback`, `ColorTokenCreationJournal`, `ColorTokenGradientHttp`, `ComponentBaselineHttp`, `EditorSectionReads`).
- [x] 4.6 В V57 выполнять `ANALYZE` только у таблиц от 64 страниц (сначала — у непустых), чтобы на свежей базе не менялись планы и блокировки SERIALIZABLE (`DraftTransactionMarkersPostgresIntegrationTest`).
- [x] 4.4 Прогнать существующие тесты журнала без изменений ожиданий: `JournalSummaryProjectionPostgresIntegrationTest`, `CompactJournalPostgresIntegrationTest`, `JournalProjectionSqlPostgresIntegrationTest` и маршрутные тесты `/changes*`.

## 6. Фоновый пересбор и замечания ревью

- [x] 6.1 `JournalStatisticsRefresher` и `JournalStatisticsRefresh` в `core/data`: очередь `Channel.CONFLATED`, `ANALYZE (SKIP_LOCKED)` таблиц с `design_system_id`, `statement_timeout = 5min`, лог успеха и сбоя; принадлежит `PostgresDatabasePool` и закрывается с ним.
- [x] 6.2 Вызвать `JournalStatisticsRefresh.afterCommit()` в `ExposedBaselineSeedScope.begin`, `GeneratedTenantTokenValueInitializer.initialize`, `ExposedTenantTokenValueCopier.copy`.
- [x] 6.3 Тест: откаченные `required` с отказом и `rollback(block)` не запускают `ANALYZE`, зафиксированная транзакция запускает (`analyze_count` у наполненной `design_system_documents`, проверка после конца прохода).
- [x] 6.4 Тест V57: после миграции таблица от 64 страниц проанализирована, меньшие — нет.
- [x] 6.5 `withJournalReadTimeout`: ранний non-local return восстанавливает лимит обычным путём; KDoc и спека говорят о лимите каждого запроса.
- [x] 6.6 Подключить `journalStatistics` во все маршрутные тесты, читающие `/changes` (кроме измерительного `JournalActionScale`, который анализирует сам).
- [x] 6.8 Сквозной тест без пересбора в тестовой обвязке: создание ДС и темы через HTTP увеличивает `analyze_count` у `token_value_revisions`, `/changes/summary` отвечает 200; без `afterCommit()` в `GeneratedTenantTokenValueInitializer` тест падает.
- [x] 6.9 `ComposeBaselineHttp`: значения темы сравниваются по `id`, порядок ответа `token-values` не задан и меняется с планом запроса.
- [x] 6.10 Фоновый пересбор пропускает таблицы меньше 64 страниц: после `ANALYZE` почти пустой `entity_edit_states` создание темы в `InProcessChatToolsIntegrationTest` шло 9 с вместо 2,6 с и на CI упиралось в таймаут `runTest`. Тесты: большая таблица проанализирована, пустая — нет; сквозной сценарий создаёт ДС и тему и ждёт пересбора `token_value_revisions`.
- [ ] 6.7 [внешняя проверка] Прогнать `integrationTest` ds-service на CI: раннер в 3–4 раза медленнее локального.

## 5. Проверки

- [x] 5.1 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew verifyFast` и интеграционные тесты ds-service (`integrationTest`) проходят.
- [x] 5.2 `detekt` и `spotlessCheck` для backend-kt проходят.
- [x] 5.3 Если правка меняет граф модулей или зависимости, обновить `.verification/module-graph.json` через `tools/verification/refresh-graph`; иначе отметить, что граф не менялся. Граф не менялся: модули и зависимости те же.
- [x] 5.4 `openspec validate keep-journal-reads-bounded --strict` проходит.
- [ ] 5.5 [внешняя проверка] Локальный контур (`./setup-local.sh`) применяет `V57` без ошибок: в логе Flyway видна миграция, а `pg_class.reloptions` у `token_value_revisions` содержит оба параметра.
