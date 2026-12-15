## 1. Подготовка

- [x] 1.1 Поднять версию `js/cli` до `0.4.0` в `package.json` и `package-lock.json` (вместо неопубликованной `0.3.1`)
- [x] 1.2 Поправить текст изменения `web-adapter-variation-templates` (выбор записи по конфигурации и шаблоны `clear` переходят в это изменение) и пример недоступного превью в изменении `visual-parity-report`; проверить оба `openspec validate --strict`

## 2. Skeleton в генераторе

- [x] 2.1 Добавить поле `exports` в `ComponentManifest`: строка реэкспорта обёртки в `index.ts` (`createComponentIndex`, `createCompositeComponent`) содержит перечисленные имена вместо `<X>` вместе с `reexports.local`; `exports` без шаблонной обёртки — ошибка генерации с именем компонента
- [x] 2.2 Добавить шаблон `templates/Skeleton/Skeleton.ts` по sdds-serv (`LineSkeleton`, `TextSkeleton`, реэкспорт `RectSkeleton`, `withSkeleton`) с импортом `./Skeleton.config`; манифест Skeleton — `exports: ["LineSkeleton", "TextSkeleton", "RectSkeleton", "withSkeleton"]` (реэкспорт ядра делает сам шаблон, как в sdds-serv); компонент с `exports` требует одну непустую конфигурацию `default`; проверить рантайм-пропсы Skeleton в API-мете и при наличии перенести их правила в шаблон
- [x] 2.3 Тесты генератора: экспорты `index.ts` Skeleton, отсутствие `Skeleton`, `exports` вместе с `reexports.local`, ошибка `exports` без обёртки; генерация и сборка пакета с компонентом Skeleton без ошибок типов

## 3. Шаблоны по конфигурациям в генераторе

- [x] 3.1 `web-mapping`: функция шаблонов пары для конфигурации (запись конфигурации → `default` → первая запись с шаблоном пары); тесты: своя пара, пара без шаблона, конфигурация без записи, отсутствие имени конфигурации, компонент без `default` (TabItem)
- [x] 3.2 Генератор: шаблоны в API компонента по конфигурациям (`toApi` в `component-source.ts`, `WebToken.configurationAdjustments`); имя конфигурации `Config` передаётся через вариации, стили, свойства, сочетания и инварианты до `Prop.createWebToken`; правило «первая конфигурация с шаблоном» заменить функцией из 3.1
- [x] 3.3 Тест генератора: конфиг темы `clear` получает значения по шаблону `clear` (стиль, сочетание, инвариант), конфиг `default` — по шаблону `default`, пара без шаблона `clear` — по шаблону `default`; конфиги Tabs `horizontal` и `vertical` не меняются

## 4. Команда шаблонов конфигураций

- [x] 4.1 Расширить `web-adapter:variation-templates`: разбор `<X>.<конфигурация>.config.ts` sdds-serv, сопоставление имён конфигураций с сидами (`hasWrapper` → `has-wrapper`), позиция `$1` по совпадению со значением сида конфигурации, базовый шаблон конфигурации по самой частой форме и шаблоны по значению для остальных, запись только отличающихся пар, предупреждения о пропусках, проверка в `--check`; обновить описание команды в её заголовке
- [x] 4.2 Тесты команды: шаблон `clear` с другой позицией `$1`, совпадающая форма не записывается, неоднозначная позиция и конфигурация без сидов — предупреждения, расхождение — ошибка `--check`
- [x] 4.3 Заполнить `styles.<конфигурация>` в `web-adapter.json` командой `--write` по клону plasma; `--check` проходит; обновить описание правила в `js/CLAUDE.md`

## 5. Payload превью

- [x] 5.1 Добавить необязательное `component.configuration` в каноническую схему `backend-kt/preview/contract/schemas/v1/preview-payload.schema.json`, пересчитать `CONTRACT.sha256` (`fingerprint.sh --write`)
- [x] 5.2 Клиент: сборка payload `WEB` передаёт имя выбранной конфигурации, payload `COMPOSE` не меняется (эталон `assembler-golden.json` прежний); тесты сборки payload `WEB` и схемы
- [ ] 5.3 [внешняя проверка] plasma-android: синхронизировать схему и фикстуры `fingerprint.sh --sync-to integration-core/preview-contract/src/commonMain/resources`; тест контракта схемы проходит (без коммита). Заблокировано (2026-12-07): копия отстала от канонической ещё до этого изменения, и Kotlin-модель plasma-android не знает прежних правок схемы — `SchemaContractTest` падает на `WOFF2` фикстуры `related-styles-woff2.json` и на отрицательной фикстуре; синхронизация откатана. Нужна правка модели в plasma-android отдельной задачей; новое поле `configuration` Android-хост не передаёт

## 6. Web-плагин превью (plasma, без коммита)

- [x] 6.1 Плагин разбирает `component.configuration` (тип `PreviewPayload`, разбор payload) и выбирает шаблоны функцией `web-mapping`; собственный индекс «первая конфигурация с шаблоном» убрать; тесты: payload `clear`, payload без конфигурации, связанный TabItem в Tabs
- [x] 6.2 Story Skeleton собраны как sdds-serv; story Table берёт связанный компонент `Skeleton` (реестр `optional`, `related`), тест: Table рисуется при `Skeleton` в `styles`
- [x] 6.3 Подключить локальный пакет генератора `0.4.0`, `manifests` и `generate`, lint, сборка и тесты плагина; собрать архив `local-dev/web-preview/preview-web-plugin.zip` с пометкой «не публиковать» и обновить `local-dev/README.md`

## 7. Сиды

- [x] 7.1 Combobox: убрать из стилей `view` и из привязок `propertyVariations` к `view` 12 свойств чипа, которые задаёт и `chipView`; свойства `*Active` оставить
- [x] 7.2 RatingInput: 22 сочетания `size` × `iconSize` из `intersections` sdds-serv (у `h4` и `h5` без `iconSize=s`) для `valueGap` и `valueGapWithLimitLabels`, 44 значения в px
- [x] 7.3 Тест сидов закрепляет оба случая: у Combobox ни одно свойство не задаётся одновременно в `view` и `chipView`, у RatingInput сочетания совпадают с `intersections`; пересчитать контрольную сумму в `resources.sha256.json` и `ComponentSeedsResourceTest.kt`; `:ds-service:feature-components:test` и `:app:test --tests '*ResourceIntegrityTest*'` проходят

## 8. Слои в инструменте сравнения

- [x] 8.1 Конфигурация `overlay` компонента (обязательный селектор корня слоя, аргументы открытия), поиск корня слоя во всём документе стороны с отдельной меткой `data-parity-overlay`, снимок в пределах видимой области стороны с пометкой обрезки, сравнение слоя отдельным блоком точки, ошибка «слой не открыт» со стороной
- [x] 8.2 Отчёт показывает результат слоя рядом с результатом поля; юнит-тесты сопоставления и результата слоя
- [x] 8.3 Описать слои Dropdown, Combobox и Tooltip; Select, Autocomplete, DatePicker, TimePicker и Popover (слой не открывается аргументом в обеих историях) перечислить в итогах

## 9. Проверка

- [x] 9.1 `js/cli`: `npm run typecheck && npm test`; `js/apps/client`: `npm test`, `npm run build`, `npm run typecheck` для тестов сравнения
- [x] 9.2 Пересобрать бэкенд стенда, опубликовать локальный архив плагина, создать новую дизайн-систему и прогнать сравнение: Skeleton, Table, Tabs, Range, DatePicker, DateTimePicker, TextArea, Autocomplete, Select, TextField, TextFieldSlider, Badge, Combobox, RatingInput, Dropdown, Tooltip; расхождения `clear` по шаблонам, Combobox и RatingInput устранены, Table сравнивается
- [x] 9.3 `openspec validate parity-followups --strict`; независимое ревью изменения с кодом
- [ ] 9.4 [внешняя проверка] После публикации пользователем генератора `0.4.0`: зависимость плагина в plasma поднята до `0.4.0`, плагин собран и проверен на опубликованном пакете, чистый архив в `local-dev`, пометка «не публиковать» снята
