## 1. Ядро plasma-new-hope (локальный клон)

- [x] 1.1 `Select`, `Combobox`, `Autocomplete`: словарь `runtimeProps` (`labelPlacement`) в файле токенов, тип пропа `labelPlacement` — `string`, проп `runtimeProps` в типах, проброс канала во встроенный `TextField`
- [x] 1.2 `Slider`: починить тип `labelPlacement` (горизонтальная ветка `'top' | 'left' | 'none'`, вертикальная `'inner' | 'outer'` без пересечения в `never`)
- [x] 1.3 Тесты: сценарии «Select с каналом на xs», «Select без канала на xs» и то же для `Combobox`, `Autocomplete`; lint
- [x] 1.4 Сборка ядра и подмена `dist`/`types` в `js/cli/node_modules` (как в `split-web-runtime-props`; не мержить)
- [x] 1.5 [внешняя проверка] Публикация ядра с каналами и типом `Slider` новой `-dev` версией и подъём точной версии в `js/cli`; версия видна в npm — `0.393.0-dev.0`

## 2. js/cli: мета и правило

- [x] 2.1 `web-mapping/core-props.ts`: `CoreProp`, `variationCoreProblem`; поле `coreProps` в `web-mapping/api-meta.ts`; JSON-фикстура примеров правила (все сценарии требования о правиле); тесты
- [x] 2.2 `generate-api-meta`: программа TypeScript по `.d.ts` (и по исходникам в режиме `--source`), конфиг из `coreConfigExportName` манифеста или `<camelName>Config`, фабрики, объединение по экспортам `^[a-z]+<Name>Config$` для appearance, свойства по веткам объединения (ветки с `never` пропускаются), виды пропсов (не из ядра → `other`), литералы без дублей в порядке объявления, предупреждение без конфига; тесты на `TextField`, `Select`, `Slider` (включая вид `labelPlacement`), `Tabs`, `Steps`, порядок `Progress.labelPlacement`
- [x] 2.3 Генератор (`component-source.ts`): ошибка до записи файлов; тест
- [x] 2.4 `import:plasma`: та же проверка; тест
- [x] 2.5 Тест: все вариации `component-seeds.json` допустимы по мете установленного пакета
- [x] 2.6 `seed-overrides.json`: пересечение `size: xs` + `labelPlacement: inner` → `none` у `Select`, `Combobox`, `Autocomplete`; `npm run seeds:update`
- [x] 2.7 minor-версия `js/cli` уже поднята в этой ветке (`0.3.0`); точная версия ядра — после 1.5

## 3. backend-kt/ds-service

- [x] 3.1 `core_props jsonb` в `core_release_components` — в общей с `split-web-runtime-props` миграции `V38__runtime_props_core_snapshot.sql` (одним PR; `V37` отдельно: новое значение перечисления нельзя использовать в той же транзакции); SQL отката
- [x] 3.2 Импорт API-меты: DTO, `openapi/documentation.yaml`, `CoreMetaProjection`, SQL-вставка `ExposedCoreReleaseImport`; мета без `coreProps` принимается; тесты импорта
- [x] 3.3 Домен `VariationCoreRules` и тест на копии JSON-фикстуры из `js/cli`; `CoreComponentPropsRepository` (ключи `runtimeProps` — `core_release_platform_params.name` свойств `enum`)
- [x] 3.4 `DsFailure.Unprocessable` с `details: JsonObject?`, `DsHttpResponses`; `VariationCoreGuard`
- [x] 3.5 Вызов `VariationCoreGuard` во всех записях вариаций и стилей: `VariationWrites.create`/`findOrCreate`, `AppearanceEditorAxisOperations` (вариация и значения вариации), `CreateVariationUseCase`, `UpdateVariationUseCase`, создание, переименование и удаление стиля, `ComponentConfigImporter`, `ComponentConfigImportSync` (не `ComponentSeedBatchWriter`); тесты ручек и операций вариации на сценарии требования о записи, тест «Создание из сидов по новому релизу»
- [x] 3.6 Отчёт совместимости: уровень вариации (`CoreProblemLocation.variationId`/`variationName`, `CoreCompatibilityIssue.details`, `issueId`, пустые `allowedActions`, `validatorVersion`), `openapi`; тест
- [x] 3.7 Сиды из `seeds:update`, `app/contracts/resources.sha256.json`

## 4. frontend-kt и клиент

- [x] 4.1 frontend-kt: DTO `dsbuilder components import-api` (`coreProps`) и тесты; отчёт совместимости frontend-kt не разбирает, а инструменты `component_axis_*` уже передают код, сообщение и `details` бэкенда как есть — правок не нужно
- [x] 4.2 Клиент: текст ошибки `VARIATION_CORE_PROP_CONFLICT` в редакторе вариации и стилей, проблема уровня вариации со ссылкой на вариацию в списке проблем; тесты

## 5. Плагин превью

- [x] 5.1 Плагин превью: генератор из локального `npm pack`; мета с `coreProps` строится при сборке и встраивается в бандл целиком, как в `web-preview-plugin` (#193): одна `public/api-meta.json`, `coreProps` добавляют к ней около 35 КБ в gzip; стори `Select`, `Combobox`, `Autocomplete` передают канал через `...rest` без правок; тесты, lint
- [x] 5.2 Новый архив `local-dev/web-preview/preview-web-plugin.zip` и блок происхождения в `local-dev/README.md`
- [x] 5.3 ~~Обобщение скрипта дозаполнения~~ — скрипт удалён; существующие дизайн-системы отдельной задачей

## 6. Проверки

- [x] 6.1 `cd js && npm run build`, тесты `js/cli` и клиента; `cd backend-kt && ./gradlew build` (с `JAVA_TOOL_OPTIONS=-Dapi.version=1.44`); `cd frontend-kt && ./gradlew build` (падает только `:cli:distributionTests` `test_https_redirects_and_downgrade_for_curl_and_wget` — установщик CLI, изменением не затронут); `openspec validate --strict`
- [x] 6.2 Локальный стенд: импорт новой меты (релиз `0.391.0-dev.0.2`, `coreProps` у 88 компонентов), вариация `Progress.title` и значение `compact` у `Progress.labelPlacement` дают `422`, `left` — `201`, отчёт ДС без новых проблем — проверено; осталось глазами: `Select` `xs` + `inner` без подписи в превью
- [x] 6.3 [внешняя проверка] Read-only запрос по dev и prod: вариации web-компонентов, нарушающие правило по новой мете; число и список приложены к изменению до импорта меты на стенды. Результат 2026-12-01 по мете ядра `0.392.0` из архива плагина: dev — 0 нарушений из 2708 web-вариаций (12 ДС), prod — 0 из 4714 (19 ДС); не проверены 5 компонентов без пропсов ядра в мете (`ButtonBase`, `Mask`, `NumberFormat`, `Overlay`, `Portal`)

## 7. Упрощение по независимому ревью (поведение не меняется)

- [x] 7.1 Пропсы ядра читаются одним запросом на набор компонентов; проверка записи и отчёт совместимости используют одну функцию проверки вариаций; стили не читаются, если пропсов ядра нет ни у одного компонента
- [x] 7.2 `TransactionCommitChecks`: убрать неиспользуемый `withoutChecks`, проверки — список
- [x] 7.3 Тест правила читает общую таблицу примеров из `js/cli` напрямую; копия в ресурсах backend и тест на совпадение удалены
- [x] 7.4 Разбор и запись `coreProps` одним `@Serializable` DTO; инвариант `CoreProp` в домене; импорты вместо полных имён

## 8. Ревью PR #206

- [x] 8.1 ds-service: `VariationCoreGuard` проверяет имена, которые экспортирует оформление (`AppearanceEditorRules.axisName` для вариации и значений), в каждом оформлении компонента; каталожные имена проверяются как раньше; `replaceRevision` отмечает вариацию и для `AppearanceVariationRevisionsTable`, `AppearanceVariationValueRevisionsTable`, `ComponentConfigImportSync` — для пакетных записей этих таблиц; `details.appearanceId`; тесты: переименование вариации и значения в оформлении, импорт, добавляющий в оформление вариацию каталога с занятым именем
- [x] 8.2 ds-service: отчёт совместимости — проблема на каждое оформление, экспортирующее вариацию (`appearanceId`, `appearanceName`, экспортируемое `variationName`, `issueId` с оформлением), вариация вне оформлений — проблема без оформления; один подъём `validatorVersion` на PR (вместе с 17.4); OpenAPI; тест
- [x] 8.3 ds-service: `ExposedTransactionRunner.rollback(context, …)` выполняет `TransactionCommitChecks` до отката; тест пробного импорта `Progress.title`
- [x] 8.4 ds-service: `duplicateError` сравнивает `coreProps` повторов (`CORE_META_CONFLICTING_COMPONENT`); тест
- [x] 8.5 `runtime-props-collision-guard.sql`: колонку `core_props` не удалять, скрипт только поясняет откат; тест `the rollback script drops the core props column` переделать под сохранение колонки
- [x] 8.6 js/cli: набор стилей вариации для проверки — та же функция, что в `toConfig`; тест булевой вариации с `true` и `false`
- [x] 8.7 Клиент: `issueEditorHref` для проблемы вариации — `section=tree`, `configuration`, `variation`, `issueId`; инспектор на «Структуре» раскрывает, прокручивает и подсвечивает вариацию, `issueId` при `section=tree` не сбрасывается; проблемы уровня вариации исключены из сопоставления назначений (`relevant`/`missing`, «Недоступные назначения», фокус); тесты
- [x] 8.8 frontend-kt `WebApiMetaNormalizer` и `backend-kt/scripts/normalize_web_api_meta.py`: повторы компонента с разными `coreProps` (без учёта порядка пропсов, `null` и `[]` различаются) — ошибка до запроса (`conflicts` в Kotlin, `ValueError` в Python); тесты на обе перестановки и на одинаковые повторы; `values: null` равно отсутствию `values`, `coreProps` не списком — ошибка; формулировки «побеждает первое вхождение» убраны
