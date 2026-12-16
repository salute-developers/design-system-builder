## 1. Миграция

- [x] 1.1 Сверить следующий свободный номер миграции с dev и релизом (`V52` занят в `release/11-12-2026` и в PR #243) и добавить `backend-kt/ds-service/runtime/src/main/resources/db/migration/V53__component_child_lookup_indexes.sql`: шапка с причиной, change-id и командами отката `DROP INDEX IF EXISTS`, `SET LOCAL lock_timeout`, 14 индексов из спеки через `CREATE INDEX IF NOT EXISTS`; индексы по `invariant_property_value_id`, `variation_property_value_id`, `style_combination_id` и `target_appearance_id` в `component_style_reference_revisions` — частичные `WHERE <колонка> IS NOT NULL`

## 2. Тесты

- [x] 2.1 Добавить в `backend-kt/ds-service/runtime/src/test` интеграционный тест с `@Category(IntegrationTest::class)` на `IsolatedPostgresDatabase`: после миграций для каждой пары «таблица — колонка» из спеки в `pg_index` есть индекс этой таблицы с этой колонкой первой; без `assume`, чтобы без Docker тест падал, а не пропускался
- [x] 2.2 Прогнать `verifyFast` и `integrationTest` в `backend-kt` (`JAVA_TOOL_OPTIONS=-Dapi.version=1.44`)

## 3. Проверка на локальном стенде

- [x] 3.1 Поднять стенд из этого ворктри на базе, где уже есть несколько дизайн-систем (база текущего стенда уже на `V52` из релиза, поэтому сначала свести ворктри с релизом или поднять отдельную базу); до миграции и после неё создать дизайн-систему через `POST /api/projects/{projectId}/design-systems` с `Prefer: respond-async` и снять разницу `pg_stat_user_tables` после перехода операции в `succeeded` и `pg_stat_force_next_flush()`, без параллельной нагрузки на стенд (редактор закрыт, задачи старта завершены): после миграции `seq_tup_read` по каждой таблице из спеки не больше числа её строк после создания; время создания до и после записать в итог задачи
