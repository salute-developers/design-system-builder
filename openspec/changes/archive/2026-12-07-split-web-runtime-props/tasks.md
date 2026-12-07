## 1. Ядро plasma-new-hope (локальный клон plasma)

- [x] 1.1 Обойти конфиги пакетов plasma: пересечения с пропом, который раскладка не передаёт корневому элементу; список приложить к изменению
- [x] 1.2 Движок: `component()` передаёт пропсы, сведённые с `defaults`, через контекст, отдельный на каждый конфиг; `getIntersectionStyles` сопоставляет с ними в styled-components-, emotion- и linaria-движках; порядок применения прежний; юнит-тесты, включая вложенные компоненты (порядок заменяет 12.x)
- [x] 1.3 `RuntimeRule`, `RuntimeSpec`, `resolveRuntimeProps`, `withRuntimeProps` (проброс `ref`, сохранение типа) с экспортом из `styled-components`; тесты порядка правил, `defaults` с `null`/`undefined`/`''`, запасных значений (вариация, `default`), перекрытия значением потребителя
- [x] 1.4 `TextField`: проп `runtimeProps`, поведение `none`/`outer`/`inner` по каналу без хардкода `xs` в `hasInnerLabel` и `hasPlaceholderPadding`; все чтения поведения (`OuterLabelWrapper`, `isInnerLabel` подсказки, `textBefore`/`textAfter`, плейсхолдер) — от значения поведения; корень — от значения вариации; без канала — прежнее поведение
- [x] 1.5 Компонент-тесты `TextField`: `none` при вариации `outer`, `inner` на `xs` по каналу, `xs` + `inner` без канала как раньше — `TextField.runtimeProps.test.tsx` и `EmbeddedTextField.runtimeProps.test.tsx` в plasma#3449; визуальные тесты не добавлялись
- [x] 1.6 `runtimeProps` с аннотацией в `TextField.tokens.ts`; валидатор `utils/eslint-plugin-plasma/lib/styleApiAnnotations.js`: тип `enum`, теги `@styleValues`/`@styleDefault`, словарь `runtimeProps`
- [x] 1.7 Тесты, линт и сборки `plasma-new-hope` (styled-components, emotion, css) и пакетов с `TextField`
- [x] 1.8 Собрать `tgz` ядра для локальной проверки DS Builder (без публикации и мержа)

## 2. API-мета в js/cli

- [x] 2.1 `ApiMetaParam`: поля `values` и `default`; `generate-api-meta` читает `runtimeProps` и проверяет аннотации
- [x] 2.2 Тесты `generate-api-meta`: корректный рантайм-проп, пустой список, `default` вне списка, `enum` и новые теги в словаре CSS-переменных

## 3. ds-service

- [x] 3.1 (номера и колонку релиза заменяет 10.1) Миграция `V26`: значение `enum` в `property_type`; миграция `V27`: `properties.enum_values text[]` и CHECK «список есть тогда и только тогда, когда тип `enum`»
- [x] 3.2 Domain: `EnumPropertyRules` — проверка объявления (список, `defaultValue`, смена типа) и значения (из списка, только литерал: без токена, `alpha`, поправки и состояний); `enum` в списке типов `ComponentModelValidation.kt` и `ComponentConfigImporter.valueTypes`
- [x] 3.3 Application: вызов проверки значения во всех путях записи — `AppearanceEditorValueOperations`, `Create*PropertyValueUseCase`, `CreateStyleCombination*`, `ComponentConfigImporter`, дублирование конфигурации, сиды
- [x] 3.4 Data: `PropertyTypeDb`, колонка `enum_values`; `values`/`defaultValue` в DTO свойства редактора; код `invalid_enum_value`
- [x] 3.5 Ручки свойств `PropertyRoutes.kt` (`POST`/`PATCH`): `values` и `defaultValue` в запросах и ответах, проверка объявления; `ExposedComponentModelRepository`
- [x] 3.6 (путь обновления списка, пропуск параметра и `invalidEnumValues` заменяет 10.2–10.3) Импорт API-меты: приём `enum` с `values`/`default` (заполняет `default_value`), путь обновления списка у существующего свойства в `ExposedApiMetaRepository`, пропуск некорректного параметра с записью в отчёт, `invalidEnumValues` в ответе
- [x] 3.7 (`invalidEnumValues` и отдельные схемы заменяет 10.3) `openapi/documentation.yaml`: `enum` в перечислениях типа, поля ручек свойств, описание ручки импорта меты с `values`, `default`, `invalidEnumValues`; контрактная проверка
- [x] 3.8 `GeneratedDesignSystemComponentInitializer`: в инициализации, в `seedIntoDraft` и по `propertyVariations` неизвестное свойство пропускается с предупреждением, остальное записывается
- [x] 3.9 Свойство `labelPlacement` типа `enum` в тестовых данных backend
- [x] 3.10 SQL-скрипт отката: удаление свойств `enum` и их значений перед откатом образа
- [x] 3.11 ~~Скрипт дозаполнения существующих дизайн-систем~~ — удалён; существующие дизайн-системы отдельной задачей (design, решение 11)
- [x] 3.12 (сценарий сокращённого списка заменяет 10.4) Тесты на testcontainers: обе миграции, ручки свойств, запись по каждому пути из 3.3 (допустимое, недопустимое, токен, поправка, состояние), импорт меты с новым и сокращённым списком, инициализация без импортированного свойства

## 4. frontend-kt

- [x] 4.1 (поле `default` и `invalidEnumValues` заменяет 10.3) `WebMetaParam`, `ApiMetaProperty` и HTTP-DTO `dsbuilder components import-api` переносят `values` и `default`; `ApiMetaImportReport` показывает `invalidEnumValues`; тесты маппера и отчёта
- [x] 4.2 Тест кодека native-конфигурации: `enum` на пересечении туда-обратно, вариация и свойство с одним именем

## 5. Веб-генератор js/cli

- [x] 5.1 `PropType` `enum` и класс `EnumProp`; `Props` создаёт его по типу из API
- [x] 5.2 `component-source.ts`: тип `enum` значения, `NativeBinding.type` с `view` как роль цветовой схемы, ключи рантайм-пропсов из API-меты независимо от наличия значений
- [x] 5.3 `Config` разбирает `combinations` в пересечения
- [x] 5.4 `web-mapping`: `buildRuntimeRules` на простых данных в общем порядке перекрытия, со списком пропущенных недопустимых значений; проходит `tsconfig.web-mapping.json`
- [x] 5.5 `createComponentConfig`: только CSS-свойства; ключи `variations` в порядке дерева (вариация с ролью цветовой схемы последней); `intersections` между `variations` и `invariants`, по числу членов и ключу членов; пересечение только с `enum` и пустой раздел не выводятся (порядок заменяет 12.x)
- [x] 5.6 Обёртки: одиночный, условный, дженерик, дженерик-условный шаблоны, обёртка оформлений и пустой компонент получают `withRuntimeProps` с ключами из меты, правилами и `mergedConfig.defaults` при рантайм-пропе в API; без него — прежний вывод; ручной шаблон с рантайм-пропом — предупреждение
- [x] 5.7 Файл дополнений сидов и его наложение в `seeds:update`: пересечение `TextField` `size: xs` + `labelPlacement: inner` → `none` в оформлениях `default` и `clear`; `toValueSeeds` оставляет значение `enum` литералом, не превращая его в ссылку на токен; перегенерировать `component-seeds.json`
- [x] 5.8 Фикстура примеров порядка перекрытия в `js/cli` (инвариант, вариации, цветовая схема по роли у вариации с другим именем, пересечения равной длины)
- [x] 5.9 Тесты генератора: пример из постановки (`height` в `intersections`, `none` в правилах `TextField.ts`), порядок по фикстуре, флаговая вариация, все шаблоны, Mask и NumberFormat с `ref` и проверкой типов, компонент без рантайм-пропа с неизменным выводом, недопустимое значение
- [x] 5.10 Поднять версию `js/cli` (`npm version minor --no-git-tag-version`)

## 6. Клиент js/apps/client

- [x] 6.1 Тип `enum` и `EnumProp` в `PROP_CONSTRUCTORS`; `values`/`defaultValue` в `api/componentRepository.ts` и `api/editorContracts.ts`; тест загрузки значения `enum` на пересечении
- [x] 6.2 `resolveSelectedProps` и `assembler.ts`: порядок движка (вариации в порядке дерева, пересечения по числу членов и ключу членов, инвариант последним), цветовая схема по роли оформления вместо имени, правило замены свойства вместе с состояниями прежнее, отбрасывание недопустимых значений `enum`; тест по фикстуре из 5.8 (порядок заменяет 12.x)
- [x] 6.3 Пометка «перекрыто инвариантом» у значения стиля и пересечения в инспекторе (порядок заменяет 12.x)
- [x] 6.4 Группа «Поведение» (`Additional` в `inspectorModel.ts`): свойства `enum` показываются и пустыми строками, унаследованное значение `enum` на пересечении редактируемо; контрол в `ComponentInspector/InspectorPropertyRow.tsx`: список, сброс, подсказка действующего значения, пометка недопустимого, без меню состояний, поправки и пикера токенов
- [x] 6.5 Превью: `assembler.ts` и `projectComponentStyles` отдают `enum` строкой, а не ссылкой на токен; данные превью Compose его не получает; тесты
- [x] 6.6 Тест записи значения в каждый источник (инвариант, вариация, пересечение)

## 7. MCP и ИИ-чат

- [x] 7.1 `ModelMcpTools` (frontend-kt `mcp-server-core`) и инструменты записи ИИ-чата отдают `values` и `defaultValue` у свойства `enum` и упоминают список в описаниях инструментов записи; тесты вывода

## 8. Web-плагин превью (plasma `packages/sdds-preview-web-plugin`)

- [x] 8.1 `resolve/properties.ts`, `resolve/related.ts`, `resolve/index.ts`: параметры `enum` из API-меты не дают CSS-переменных, их значения собираются в `runtimeProps` (с запасными значениями) у компонента и связанных компонентов
- [x] 8.2 `render.tsx` (`storyProps`) и сторис `TextField` передают `runtimeProps` в компонент
- [x] 8.3 Подключить генератор из 5.10 локальной ссылкой (`npm pack`) и пересобрать `public/api-meta.json`; после публикации из 9.6 — заменить на точную версию из npm
- [x] 8.4 Тесты, линт и сборка плагина; архив `local-dev/web-preview/preview-web-plugin.zip` по скиллу `web-preview-plugin-flow`

## 9. Проверки

- [x] 9.1 `cd js && npm run build`, `npm run typecheck && npm test` в `js/cli`, `npm test` в `js/apps/client`
- [x] 9.2 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew build detekt spotlessCheck`
- [x] 9.3 `cd frontend-kt && ./gradlew build detekt spotlessCheck`
- [x] 9.4 Локальная генерация пакета `base` с `tgz` ядра: `TextField.config.ts` и `TextField.ts` соответствуют спеке, пакет собирается
- [x] 9.5 [внешняя проверка] Локальный стенд в браузере через Playwright: на пересечении `size: xs` + `labelPlacement: outer` задать `height: 500px` и `labelPlacement: none`; в превью подпись скрыта, высота 500px; снимок экрана как доказательство
- [x] 9.6 [внешняя проверка] Публикация ядра `plasma-new-hope` с `withRuntimeProps` и генератора `@sddsjs/design-system-builder-generator` с `buildRuntimeRules` — обе версии видны в npm: ядро `0.393.0-dev.0`, генератор `0.3.0`
- [x] 9.7 Визуальная проверка `TextField`, `Button` и `Select` пакета `base` в styled-components- и css-сборках после смены порядка ключей `variations`; снимки до и после
- [x] 9.8 ~~Прогон скрипта дозаполнения~~ — скрипт удалён (3.11)

## 10. Версии Core (после ребейза на dev)

- [x] 10.1 Ребейз на `origin/dev` с разбором конфликтов; миграции переименовать в `V34__property_type_enum.sql` и `V35__property_enum_values.sql` (позже объединена с колонкой `core_props` изменения `runtime-props-collision-guard` в `V35__runtime_props_core_snapshot.sql`), `V35` добавляет `enum_values` и CHECK также в `core_release_properties`; колонка в `PropertyCatalogTable` и поле в списке `fields` проекции `PropertiesTable`; тесты миграций (`FlywayPostgresIntegrationTest`, счёт версий в `FlywayAdoptionIntegrationTest`); при следующем ребейзе на `origin/dev` (там уже `V34__design_system_visibility.sql` и `V36__compose_baseline_core_binding.sql`) миграции переименованы в `V37__property_type_enum.sql` и `V38__runtime_props_core_snapshot.sql`
- [x] 10.2 `CoreMetaProjection`: ключ `values` в порядке меты только у `enum`; `ExposedCoreReleaseImport.insertProperties` пишет `enum_values`; `ExposedApiMetaRepository.writeProperty` пишет `enum_values` и `default_value` при создании; тесты: новый релиз со списком, прежний релиз не меняется, тот же релиз с другим списком → `409 CORE_RELEASE_IMMUTABLE`, повторный импорт прежнего релиза без `enum` совпадает
- [x] 10.3 Проверка параметра `enum` в `CoreMetaValidation.propertyError` (`CORE_META_INVALID_PROPERTY`); HTTP: `values` и существующее `defaultValue`, поле `default` убрать (`ImportApiMetaRequest`, `HttpApiMetaRemoteSource`), CLI переводит `default` в `defaultValue`; убрать `invalidEnumValues` из ответа, `ApiMetaImportReportResponse` и отчёта CLI; в `openapi/documentation.yaml` свести схемы с существующей `ImportApiMetaResponse`
- [x] 10.4 Проверка записи по выбранному Core: `CoreValueCompatibility.literalFits` и `ComponentConfigImportContext` получают список, вызовы в `AppearanceEditorValueOperations`, `CoreAssignmentValidation`, `CoreValueProblems`, `ImportedCoreAssignment`; на всех путях записи код `invalid_enum_value`; в отчёте совместимости проблема `CORE_ENUM_VALUE_UNAVAILABLE`; `PATCH .../properties` у свойства из релиза → 409 `CORE_RELEASE_PROPERTY_IMMUTABLE`; тесты со сменой релиза
- [x] 10.5 Клиент: `coreIssueMessages` для `CORE_ENUM_VALUE_UNAVAILABLE`, в `InspectorPropertyRow` для `enum` список с пометкой недопустимого вместо поля только для чтения; `InspectorCompatibility.test.tsx`
- [x] 10.6 Инициализация по общему каталогу, `seedIntoDraft` по выбранному Core, без пустых компонентов; тесты
- [x] 10.7 SQL аварийного отката: отключение `core_release_properties_immutable`, снятие CHECK, `enum` → `value` в `properties` и `core_release_properties`, очистка `enum_values`, включение триггера
- [x] 10.8 Пересоздать локальный стенд (`./setup-local.sh --reset`), импортировать web-релиз с `labelPlacement` под dev-версией, переключить на него дизайн-систему и проверить пример с пересечением; проверки из 9.1–9.3; нормализатор локального bootstrap `backend-kt/scripts/normalize_web_api_meta.py` переносит `values` и `defaultValue`

## 11. Предупреждение о пересечении в инспекторе

- [x] 11.1 Подпись первого пункта списка вариации в `InspectorVariants.tsx` из `previewSelection(config, {})`: «По умолчанию (<стиль>)», если стиль есть в вариации, иначе «Не выбрано»; тесты `ComponentEditor.test.tsx` (web со стилем по умолчанию, удалённый стиль по умолчанию, Compose с первым стилем)
- [x] 11.2 (поиск вариации уточнён в 17.6) `inspectorModel.ts`: `collectProperties` считает набор превью через `previewSelection` и добавляет строке текст предупреждения по правилам спеки; подсказка `enum` («Применится») и запасное значение одноимённой вариации — по набору превью; тесты: сценарий `xs`, явное пересечение, равные значения, пустая строка, инвариант задаёт свойство, ничего не выбрано
- [x] 11.3 `InspectorSections.tsx` и `InspectorPropertyRow.tsx`: `PropertyWarningIndicator` без `blocking`, объединение с текстом устаревания, блокирующая проблема вместо предупреждения; тест доступного имени значка
- [x] 11.4 Проверка на локальном стенде в браузере: только `Size = xs` — строка `Height` с предупреждением, превью 500px; `xs` + `outer` — без предупреждения; подписи «По умолчанию (…)»

## 12. Порядок перекрытия: инвариант, вариации, пересечения

- [x] 12.1 Ядро (клон plasma): стили корня в `engines/styled-components.tsx` и `engines/emotion.tsx` — `base`, `invariants`, вариации, `intersections`, `responsive`; `engines/linaria.tsx` — тот же порядок классов; описание порядка в `runtimeProps` (комментарии и `RuntimeSpec`); тесты движка (в том числе перевернуть «инварианты перекрывают пересечения» в `engines.test.tsx`): значение стиля и пересечения перекрывает инвариант в styled-components и emotion; запись в changelog ядра — сообщением коммита ядра (CHANGELOG plasma собирает CI)
- [x] 12.2 Генератор `js/cli`: разделы конфига в порядке `defaults`, `invariants`, `variations`, `intersections` (`createComponentConfig.ts`); `buildRuntimeRules` ставит правило инварианта первым; комментарии `runtime-rules.ts`, `componentBuilder/config.ts`; общая фикстура `web-mapping/__fixtures__/override-order.json` и тесты `web-mapping`, снимки генератора; `import-plasma-component.ts` сообщает (`note`), когда токен, уведённый в инварианты, задан и обычной вариацией; версия `js/cli` уже поднята в ветке
- [x] 12.3 Клиент: `resolveSelectedProps` накладывает инвариант первым (опция `invariant: false` остаётся для инспектора); `projectComponentStyles` (`composePreview/draft.ts`) отдаёт стили связанных компонентов в `variationOrder`; комментарии `selectedProps.ts`, `draft.ts`; убрать пометку «перекрыто инвариантом» (`withInvariantMark`, `overriddenByInvariant` в `inspectorModel.ts`, `InspectorSections.tsx`, `InspectorPropertyRow.tsx`, стили в `inspector-controls.css`); тесты `selectedProps.order`, `selectedProps.states`, `selectedProps.fixture`, `enumPreview`, `InspectorPropertyRow.enum`, `InspectorPropertyRow.combinationStates`, сценарии спеки «Стиль перекрывает инвариант», «Инвариант под пересечением»
- [x] 12.4 Предупреждение превью у строки инварианта: базовое значение превью из стиля или пересечения по умолчанию, только у строки с заданным базовым значением; тексты «… из стиля <вариация>: <стиль> (по умолчанию)» и «… из пересечения … (<стили> - по умолчанию)»; у строки стиля и пересечения условие про инвариант убрать; тесты `inspectorModel.enum.test.ts` и `InspectorPropertyRow.enum.test.tsx` под текущий текст (дефис, без точки), сценарии спеки про строку инварианта
- [x] 12.5 Web-плагин превью (plasma `packages/sdds-preview-web-plugin`): `createRuntimeSpec` ставит правило инварианта первым, `createThemeConfig` и `related.ts` кладут инварианты перед стилями вариаций и сохраняют порядок вариаций от клиента; комментарий `resolve/properties.ts`; тесты плагина; пересобрать архив `local-dev/web-preview/preview-web-plugin.zip`
- [x] 12.6 Проверки: тесты клиента, `js/cli`, ядра и плагина, `cd js && npm run build`; сгенерированный пакет с `height` на инварианте и стиле — значение стиля в styled-components-сборке (css-сборка — вместе с 9.7); на локальном стенде — свойство на инварианте и на стиле: превью берёт значение стиля, строка инварианта с предупреждением
- [x] 12.7 [внешняя проверка] Запрос только на чтение на dev и prod: число дизайн-систем, где свойство задано на инварианте и на стиле или пересечении с разными значениями, и где инвариант задаёт состояния, а стиль — только базу; результат — в описание PR. Результат 2026-12-01: prod — 0; dev — одна ДС `base`: web `Badge.height` (оформление `default`, инвариант `8`, стили размеров `16`–`28`: сейчас действует инвариант, после — стиль) и 8 свойств Compose (`Carousel.next/prevButtonStyle`, `CircularProgressBar.valueEnabled`, `IconTabItem.counterPadding`, `Tabs.overflowNext/PrevIcon` в двух оформлениях); случаев «инвариант задаёт состояния, стиль — только базу» нет

## 13. Полная обратная совместимость движка

- [x] 13.1 (поля перенесены в `options` в 15.1) Флаги конфига `invariantsFirst` и `intersectionsByComponentProps` в `ComponentConfig`; без них порядок стилей и сопоставление пересечений в styled-components, emotion и linaria — как в опубликованном ядре, контекст пропсов не создаётся
- [x] 13.2 С `intersectionsByComponentProps`: пара пересечения сравнивается со значением корня, а при `undefined` у корня — с пропом компонента; тест `Progress` (вычисленное значение корня важнее) и тесты конфига без флагов
- [x] 13.3 Плагин превью ставит оба флага в конфиг связанных компонентов; тесты
- [x] 13.4 Сборка ядра, генератора, плагина; новый архив плагина в `local-dev/web-preview`
- [x] 15.6 Сборка сгенерированного пакета (`npm run build`) проходит целиком: генератор импортирует объект токенов ядра, только если конфиг на него ссылается (у `Popup`, `Portal`, `Overlay` и др. экспорта `<x>Tokens` нет); css-сборка берёт `@salutejs/plasma-new-hope/css`, а не styled-components-корень, и вычисляет ядро из `node_modules` через shaker linaria; проверено на пакете из `js/cli/.sdds` с ядром из текущего `dev` plasma
- [x] 15.5 Публикация ядра с `options` и подъём точной версии `@salutejs/plasma-new-hope` в `js/cli`: опубликованная `0.391.0-dev.0` поле `options` молча игнорирует (2026-12-04: `js/cli` на `0.393.0-dev.0`, `npm run typecheck && npm test` — 206 из 206)
- [x] 13.5 (заменена 15.2) Генератор включает флаги одним модулем пакета `src/components/engine.ts` (обёртка `component` ядра); все обёртки и ручные шаблоны (`TabsController`, `Calendar`, `Notification`, `Toast`, `ViewContainer`, `Steps`) берут `component` из него; конфиги без флагов; тесты
- [x] 13.6 Спецификация рантайм-пропсов в обёртке объявляется с типом `RuntimeSpec` ядра: правила с разным набором ключей `when` без типа не проходили проверку типов сгенерированного пакета; проверено `tsc` сгенерированного пакета

## 14. Упрощение по независимому ревью (поведение не меняется)

- [x] 14.1 Запись значения читает строку свойства один раз и передаёт её проверке `enum`; одна фабрика `StoredPropertyValue`; одна константа пустого набора состояний
- [x] 14.2 Импорт конфигурации берёт описания `enum` из кеша строк свойств, без запроса на каждую запись пакета
- [x] 14.3 Дублирование оформления проверяет `enum` при копировании значений, без отдельного полного чтения
- [x] 14.4 PATCH свойства считает наличие значений только при смене типа через `enum`
- [x] 14.5 Клиент: одно сведение превью на инспектор, стили по умолчанию один раз на блок «Вариации», ключ пересечения один раз до сортировки; лишние экспорты, `coreIssueText` везде
- [x] 14.6 Генератор: одна функция блока «спецификация + `mergeConfig` + `withRuntimeProps`», `Config` один раз на оформление, манифесты читаются один раз; мёртвые методы; импорт `engine` в шаблонах после импортов пакетов (импорт `engine` убран в 15.2)

## 15. Настройки движка в `options` конфига

- [x] 15.1 Ядро: оба флага — поля `options` конфига (`ComponentConfigOptions`), а не корня `ComponentConfig`; styled-components, emotion, linaria и `component()` читают `options`; без `options` поведение и шаблоны корня прежние; тесты движка и `TextField`
- [x] 15.2 Генератор: блок `options` с обоими флагами первым разделом каждого `*.config.ts`; модуль `src/components/engine.ts` и `createEngine` удалены; обёртки и ручные шаблоны берут `component` из ядра, шаблоны — как до изменения; тесты; вывод на данных `js/cli/output` отличается только блоком `options` и импортом
- [x] 15.3 Плагин превью: `createThemeConfig` ставит тот же блок `options`; тесты
- [x] 15.4 Сборка ядра и плагина от текущего `dev` plasma, новый архив плагина в `local-dev/web-preview` (локальная метка Core `0.392.0-local.1`)

## 16. Ревью ядра (plasma#3449)

- [x] 16.1 Обход раскладок ядра: для каждого компонента сидов — вариации, которые раскладка не передаёт главному корню, и вычисленные значения; результат в `plasma-intersections-audit.md`
- [x] 16.2 Ядро: `options.intersectionsByComponentProps` — список вариаций (`readonly string[]`); базовые конфиги из обхода объявляют свои списки (`TextField` — `chipView`, `Chip` — `pilled`, `ButtonGroup` и `TextFieldGroup` — `stretching`, горизонтальные `Tabs` и `SegmentGroup` — `stretch`, `Pagination` — `type`); `mergeConfig` сводит `options` по ключам; движок берёт проп компонента только для ключей списка; контекст создаётся, только если есть пересечение с ключом из списка; значение не массив (прежнее `true`) — как без списка; тип поля и JSDoc `ComponentConfigOptions` в `engines/types.ts`; тесты: обёртка чипа, `hintView` без подсказки, `readOnly` при `disabled`, слияние `options`
- [x] 16.3 Ядро: проп `runtimeProps` → служебный `_runtimeProps` с `@internal` у `TextField`, `Select`, `Combobox`, `Autocomplete` и встроенного поля `Select`; `withRuntimeProps` передаёт и читает `_runtimeProps`; словарь `runtimeProps` в файлах токенов не переименовывается; проп вырезается из `.d.ts` (`stripInternal`), тип `TextFieldRuntimeProps` остаётся экспортированным
- [x] 16.4 Ядро: `resolveRuntimeProps` проверяет ключи спецификации как собственные, значения потребителя — по ключам и спискам спецификации; тесты
- [x] 16.5 Ядро: Cypress-тест канала у `Select`, повторяющий `EmbeddedTextField.runtimeProps.test.tsx`, удалён
- [x] 16.6 Генератор: блок `options` только с `invariantsFirst: true`; комментарии про проп канала (`generate-api-meta.ts`, `props/enum.ts`, `createRuntimeSpec.ts`, `componentBuilder/type.ts`) и клиента (`composePreview/assembler.ts`) называют `_runtimeProps`; версия `js/cli` в ветке уже поднята до `0.3.0`; тесты и `npm run typecheck`
- [x] 16.7 Плагин превью: `createThemeConfig` без `intersectionsByComponentProps`, сторис и `render.tsx` передают `_runtimeProps`; тесты
- [x] 16.8 Ответы в plasma#3449: значение корня `labelPlacement` с каналом — решение 4; правила `when` по пропсам компонента — правила моделируют выбранные потребителем вариации; `DatePicker`, `DateTimePicker`, `TimePicker`, `Range` и `TextArea` — вне этого изменения

## 17. Ревью PR #206

- [x] 17.1 js/cli: `component-source.ts` читает корневой `view` и `variations[].view` (нормализация в обычные записи, стиль — из `binding` записи, не из ключа), вариация схемы — и по `binding` записей `view`; тест на выводе `ConfigCodec.encode` (frontend-kt) с ролью схемы
- [x] 17.2 js/cli: `defaults` флаговой вариации — булево `true`, выключенный флаг (в том числе `defaultValue = false` булевой вариации) не выводится; тест `<C />` и `<C pilled />` с правилом; то же в `createThemeConfig` плагина, если он строит `defaults` флага
- [x] 17.3 js/cli: `generate-api-meta` отклоняет `@styleProp` у ключа `runtimeProps`, отличный от ключа, и `id`, совпадающий с CSS-токеном; тест
- [x] 17.4 ds-service: `enumProblem` проверяет сохранённую запись целиком через `EnumPropertyRules.validateValue` (токен остаётся только `CORE_VALUE_TYPE_CONFLICT`); `validatorVersion` — общий подъём с 8.2 `runtime-props-collision-guard`; клиент: выбор литерала очищает поправку и состояния; тест смены типа на `enum`
- [x] 17.5 ds-service: `GeneratedDesignSystemComponentInitializer` — пропуск до проверок ссылок, недостающие токены только у записываемых значений; тест
- [x] 17.6 Клиент: «Применится» — вариация по имени в оформлении, равному `paramName`; тест переименования
- [x] 17.7 Клиент: литерал `enum` без срезания скобок в автосохранении, `setCombinationValue` получает признак литерала и не ищет токен; тесты
- [x] 17.8 Клиент: `EnumProp.isInvalid()` учитывает `hasExtras()` — запись с поправкой, `alpha` или состояниями не участвует в сведении (инспектор, «Применится», web- и Compose-превью), значение берётся из источника с меньшим приоритетом, инспектор показывает запись с пометкой; тест на фикстуре `TextField` (`labelPlacement = none`, поправка `1`)
- [x] 17.9 ds-service: платформенные поправки инварианта и значения вариации к свойству `enum` отклоняются (`invalid_enum_value`) в ручках создания и изменения; дублирование оформления учитывает платформенные поправки при проверке `enum`; тесты
- [x] 17.10 `split-web-runtime-props.sql`: CHECK `enum_values` не снимать; тест: после отката ограничения на месте
- [x] 17.11 По независимому ревью: запись литерала `enum` редактором снимает платформенные поправки значения инварианта и вариации (и при неизменном литерале); клиент считает недопустимой и запись только с состояниями без базового значения; тест дублирования покрывает поправку только у вариации; тесты
- [x] 17.12 По ревью PR #206: PATCH значений инварианта и вариации (автосохранение инспектора) с литералом `enum` снимает платформенные поправки строки; удаление поправок значения — общее в `EditorWrites`; тесты PATCH и PUT: поправки удалены, дублирование проходит
