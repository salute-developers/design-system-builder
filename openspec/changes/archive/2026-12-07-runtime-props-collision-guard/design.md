## Контекст

Веб-генератор собирает компонент как `component(mergeConfig(<core>Config, config))`, обёрнутый в
`withRuntimeProps` (`split-web-runtime-props`). Движок ядра выбирает CSS вариации по пропу с её именем и передаёт
все пропсы в `layout` и `Root` без фильтрации (`engines/styled-components.tsx`, `engines/common.tsx`). Имя
вариации — это проп ядра, имя стиля — его значение.

Базовые `variations` конфига ядра не годятся как список «пропсов вариаций»: у `Select`, `Table`, `Tree` они
пустые, у `Combobox` неполные — вариации объявляют конфиги платформ (sdds-serv, plasma-web). Зато типы ядра
выражают соглашение: пропсы вариаций (`view`, `size`, `chipView`, `hintSize`, …) объявлены в ядре как `string`,
пропсы с поведением — перечислением литералов (`orientation: 'horizontal' | 'vertical'`,
`labelPlacement: 'top' | 'left' | 'none'` у `Progress`) или булевым. Прогон по сидам (`ядро 0.391.0-dev.0`, с
объединением конфигов по appearance): 185 вариаций совпадают с пропсами-строками ядра, 24 — с пропсами-перечислениями,
и у всех 24 имена стилей входят в перечисление (`ButtonGroup.orientation`, `Slider.pointerSize`, `Pagination.type`,
…), 11 флаговых — с булевыми, 14 имён не являются пропсами ядра; нарушений нет.

## Цели / Вне целей

**Цели:**

- одно правило допустимости вариации, вычисляемое из типов ядра, с одинаковым результатом в `js/cli` и ds-service;
- отказ на записи, блокирующая проблема для существующих вариаций и ошибка генератора;
- канал `labelPlacement` у `Select`, `Combobox`, `Autocomplete`, чтобы поведение их подписи задавалось данными.

**Вне целей:**

- скрытое поведение по имени стиля у пропсов-строк: размер иконок по `size` (`Dropdown`, `Calendar`, `File`,
  `Attach`, `NumberInput`, `Tree`, `sizeToIconSize`, `Table`, `RatingInput`, `LinkButton`, `Hint` у
  `InformationWrapper`, `TextField`, `TextArea`), логика по `view` (`Tabs`, `Segment`, `Table`, `Accordion`, `Grid`), подпись `TextArea`
  на `xs`. Отдельная задача: перенос в токены или `runtimeProps`;
- каналы у `Progress` и `Slider`: `labelPlacement` у них — перечисление, вариацию со стилями вне перечисления
  правило отклонит. У `Progress` вариация со стилями `top`/`left`/`none` корректна без канала. У `Slider` тип
  `labelPlacement` в ядре сломан: в горизонтальной ветке объединения пересекаются `'top' | 'left' | 'none'` и
  `'inner' | 'outer'` и дают `never`, поэтому type checker видит только `'inner' | 'outer'`; правило наследует эту
  ошибку типов, тип чинится в ядре (задача);
- Compose и нативные платформы: там вариация не становится пропом ядра.

## Решения

### 1. Правило допустимости вариации

Для компонента `C` с описанием пропсов и вариации `V` со стилями `S` (сравнение имён точное, после `trim`). Проверяются
два набора имён: каталожные (имя вариации и её стилей) и имена, которые экспортирует каждое оформление, где вариация
есть, — имя вариации и имена её значений в оформлении (`displayName`, а при пустом — каталожное имя;
`AppearanceEditorRules.axisName`, как в `ComponentConfigBuilder`). Пакет получает имена оформления, и проверка только по
каталогу пропускала переименование в оформлении (`density` → `title`), которое генератор потом отклонял; каталожная
проверка остаётся, потому что каталожные имена — запасные имена оформления и ручки каталога пишут стили, ещё не
попавшие в оформление.

```mermaid
flowchart TD
    A[V — проп корня C?] -- нет --> OK[допустимо]
    A -- да --> K[V — ключ runtimeProps C?]
    K -- да --> OK
    K -- нет --> T{вид типа пропа}
    T -- string --> OK
    T -- literals --> L[каждый стиль из S — литерал?]
    L -- да --> OK
    L -- нет --> X1[нарушение: стили вне списка]
    T -- boolean --> F[V флаговая?]
    F -- да --> OK
    F -- нет --> X2[нарушение: булев проп]
    T -- other --> X3[нарушение: имя занято]
```

Вид типа пропа (тип без `null`/`undefined`, у объединения пропсов корня — объединение по всем веткам):

- проп, ни одно объявление которого не лежит в пакете ядра (атрибуты HTML из `@types/react`: `title`, `type`,
  `hidden`, `disabled` и т. п.), — всегда `other`, независимо от типа; остальные виды — только для пропсов с
  объявлением в ядре;
- `string` — тип содержит `string` (`string | number` у `Spinner.size` — тоже `string`);
- `literals` — объединение строковых литералов; список хранится без дублей в порядке первого появления при обходе
  узлов типа (`typeNode`) объявлений, а не `type.types` — так `Progress.labelPlacement` даёт `top`, `left`, `none`,
  как в исходнике;
- `boolean` — `true` присваивается типу и тип не содержит `string`;
- `other` — всё остальное (числа, функции, узлы React, объекты, атрибуты HTML).

Флаговая вариация — единственный стиль `true` (`js/cli/src/generator/componentBuilder/variation.ts`). Вариация без
стилей проверяется только по имени (виды `string`, `literals` — допустимо, `other` — нарушение; `boolean` —
допустимо до появления стилей).

Ключ `runtimeProps` допускает любые стили: сгенерированный пакет передаёт канал, поведение ядро берёт из него.
Поэтому ядро, объявляя проп ключом канала, расширяет его публичный тип до `string`, иначе стиль вне списка не
пройдёт проверку типов пакета.

Компонент без описания пропсов (старый релиз Core, конфиг не найден) правилом не проверяется.

**Отклонённые альтернативы:**

- «Вариации базового конфига ядра свободны» — базовые `variations` пустые у `Select`, `Table`, `Tree`; правило
  заняло бы `view` и `size` во всех дизайн-системах.
- Список занятых имён в DS Builder — устаревает с каждым релизом ядра и не покрывает атрибуты HTML.
- Аннотация «проп вариации» в ядре — дублирует то, что уже выражено типом.

**Ограничение:** проп-строку правило считает пропом вариации и скрытое поведение по имени стиля не ловит
(например, `labelPlacement: string` у `Select` до канала). Соглашение для ядра: поведение пропа с закрытым
списком выражается перечислением или ключом `runtimeProps`.

### 2. Описание пропсов в API-мете

```ts
export type CorePropKind = 'string' | 'literals' | 'boolean' | 'other';
export interface CoreProp {
    name: string;
    kind: CorePropKind;
    /** Только у `literals`. */
    values?: string[];
}
export interface ApiMetaComponent {
    componentName: string;
    params: ApiMetaParam[];
    /** Пропсы корня ядра; без поля правило не применяется. */
    coreProps?: CoreProp[];
}

export interface VariationCheckInput { name: string; styles: string[] }
export type VariationProblem =
    | { kind: 'reserved'; coreProp: string }
    | { kind: 'boolean'; coreProp: string }
    | { kind: 'values'; coreProp: string; styles: string[]; allowed: string[] };
export function variationCoreProblem(
    component: ApiMetaComponent | undefined,
    variation: VariationCheckInput,
): VariationProblem | undefined;
```

`generate-api-meta` строит программу TypeScript по `.d.ts` установленного пакета (около 0,4 с) и для каждого
компонента меты берёт экспорт конфига ядра так же, как генератор: `coreConfigExportName` манифеста
`templates/<C>/component.json` (`web-mapping/core-exports.ts`), иначе `<camelName>Config`. Конфиг-фабрика
(`stepsConfig`) — тип возврата вызова. Пропсы корня — параметр сигнатуры вызова типа возврата `layout`
(`ForwardRefExoticComponent<P>`); у объединения — свойства каждой ветки, описания одного пропа из разных веток
объединяются (ветка, где проп `never`, пропускается; `getAllPossiblePropertiesOfTypes` не входит в публичный API
TypeScript). Компонент с
конфигами по appearance (манифест хранит `{ prop, default }`: `Tabs`, `TabItem`, `IconTabItem`) получает
объединение пропсов всех экспортов пакета вида `^[a-z]+<Name>Config$` (`horizontalTabsConfig`,
`verticalTabsConfig`). Конфиг не найден — поля нет, предупреждение с именем компонента (сейчас это `ButtonBase`,
`Mask`, `NumberFormat`, `Overlay`, `Portal`, `Resizable`, `SSRProvider`). Режим `--source` (исходники без `.d.ts`)
строит программу по исходникам пакета тем же способом.

### 3. Хранение в ds-service

Миграция `V35` (общая с `split-web-runtime-props`: изменения едут одним PR) добавляет в `core_release_components` колонку `core_props jsonb` (`NULL` — данных нет; формат —
массив `CoreProp`). Колонка заполняется из `normalized_meta` в `CoreMetaProjection` и SQL-вставке
`ExposedCoreReleaseImport`; идемпотентность импорта по `normalized_meta` сохраняется, поэтому новая мета требует
новой версии ядра. Неизменяемость релиза не нарушается: триггер построчный (`BEFORE UPDATE OR DELETE`), а
`ALTER TABLE ADD COLUMN` его не задевает.

Ключи `runtimeProps` компонента — имена `core_release_platform_params.name` у свойств `enum` того же снимка.

```kotlin
// domain
data class CoreProp(val name: String, val kind: CorePropKind, val values: List<String>?)
enum class CorePropKind { STRING, LITERALS, BOOLEAN, OTHER }
data class CoreComponentProps(val props: Map<String, CoreProp>, val runtimeKeys: Set<String>)
sealed interface VariationCoreProblem {
    val coreProp: String
    data class Reserved(override val coreProp: String) : VariationCoreProblem
    data class BooleanNotFlag(override val coreProp: String) : VariationCoreProblem
    data class ValuesOutside(override val coreProp: String, val styles: List<String>, val allowed: List<String>) : VariationCoreProblem
}
object VariationCoreRules {
    fun problem(core: CoreComponentProps?, name: String, styles: List<String>): VariationCoreProblem?
}
// application
interface CoreComponentPropsRepository {
    /** Описание по релизу Core, выбранному дизайн-системой; null — данных нет. */
    fun forDesignSystem(designSystemId: UUID, componentId: UUID): CoreComponentProps?
}
// core/data: проверки перед фиксацией транзакции
object TransactionCommitChecks {
    fun register(id: String, check: () -> DsFailure?)
}
// feature-components/data: отметки из replaceRevision, проверка затронутых вариаций перед фиксацией
internal object VariationCoreGuard {
    fun touchVariation(variationId: UUID)
    fun touchStyle(styleId: UUID)
    fun coreProps(componentId: UUID): CoreComponentProps?
}
```

Правило в `js/cli` и в Kotlin проверяется общей таблицей примеров (JSON-фикстура в `js/cli`, копия в ресурсах
теста ds-service).

### 4. Проверка записи

Записи вариаций и стилей разбросаны: `VariationWrites.create`/`findOrCreate`, `AppearanceEditorAxisOperations`
(`addAxis`, значения вариации — редактор, MCP `component_axis_*`, ИИ-чат), `CreateVariationUseCase`,
`UpdateVariationUseCase`, создание, переименование и удаление стиля, `ComponentConfigImporter` и
`ComponentConfigImportSync`. Вместо проверки в каждой ветке все они пишут редакции вариаций и стилей через
`replaceRevision`: он отмечает затронутую вариацию или стиль в транзакции (в том числе редакции вариации и её значений в
оформлении — `AppearanceVariationRevisionsTable`, `AppearanceVariationValueRevisionsTable`: переименование в оформлении
меняет экспортируемое имя). Импорт конфигурации пишет связи оформления пакетно через `ComponentConfigImportSync`
(`write`, `remove`, `batchInsert`) мимо `replaceRevision`, поэтому sync отмечает вариацию сам для записей этих двух
таблиц: иначе импорт, который добавляет в оформление существующую вариацию каталога с занятым именем, прошёл бы мимо
проверки (имя в оформлении импорт не задаёт, а сохраняет прежнее), а `VariationCoreGuard` регистрирует проверку
в `TransactionCommitChecks` (core). `ExposedTransactionRunner` выполняет зарегистрированные проверки после успешного
блока и до фиксации; отказ откатывает транзакцию так же, как отказ блока. Пробный прогон (`dryRun` импорта
конфигурации) выполняет те же проверки до своего отката: иначе они читали бы уже откатанное состояние, и пробный
импорт `Progress.title` отвечал бы успехом, а применение — `422`. Создание из сидов пишет пакетно мимо
`replaceRevision` и поэтому не проверяется. Нарушение — `DsFailure.Unprocessable` с кодом
`VARIATION_CORE_PROP_CONFLICT` и структурными `details` (`componentId`, `variation`, `coreProp`, `kind`, `styles`,
`allowed`, а для нарушения в именах оформления — `appearanceId`): `Unprocessable` расширяется полем `details: JsonObject?`, `DsHttpResponses` отдаёт его объектом.
`422`, а не `409`: `409 VARIATION_NAME_CONFLICT` уже означает уникальность имени.

Создание ДС из сидов (`ComponentSeedBatchWriter`, `GeneratedDesignSystemComponentInitializer`) проверку **не**
проходит. Сиды проверены тестом по мете пакета `js/cli`, но на стенд может быть импортирован более новый релиз,
по которому проп стал перечислением или `other`; отказ создания отказал бы в новых ДС всем пользователям. Такое
нарушение всплывает блокирующей проблемой отчёта совместимости новой ДС, а сиды правятся следующим
`seeds:update`.

### 5. Отчёт совместимости

Новый уровень проблемы — вариация: `CoreProblemLocation` получает `variationId` и `variationName`,
`CoreCompatibilityIssue` — `details`, `validatorVersion` повышается (один подъём на весь PR вместе с проверкой `enum`
из `split-web-runtime-props`). Проблема строится для каждого оформления, которое экспортирует вариацию с нарушением:
место содержит `appearanceId`, `appearanceName` и экспортируемое имя `variationName`, `issueId` —
`appearance:<appearanceId>:variation:<variationId>:CORE_VARIATION_PROP_CONFLICT`. Вариация, которой нет ни в одном
оформлении, но каталожные имена которой нарушают правило, даёт проблему без оформления (`appearanceId = null`,
`issueId` — `variation:<variationId>:CORE_VARIATION_PROP_CONFLICT`). Проблема блокирующая, `allowedActions` пустой:
исправление — переименовать вариацию или стили в редакторе; MCP — текст с `details`.

Клиент открывает проблему вариации ссылкой `section=tree&configuration=<appearanceId>&variation=<variationId>&issueId=…`
(без оформления — текущее оформление компонента): инспектор переключается на «Структуру», раскрывает и прокручивает
к строке вариации и подсвечивает её так же, как строку проблемного свойства; `issueId` при `section=tree`
сохраняется. Проблемы уровня вариации не сопоставляются с источниками значений: они не попадают в «Недоступные
назначения» и фильтр проблем инспектора по свойствам.

### 6. Генератор и `import:plasma`

`component-source.ts` проверяет вариации функцией `variationCoreProblem` той же меты установленного пакета, из
которой берёт рантайм-ключи, и падает до записи файлов. Набор стилей вариации для проверки вычисляется той же
функцией, что и для генерации: булева вариация с записями `true` и `false` проверяется со стилями `true`, `false` и
отклоняется, а не проходит как флаг. Сообщение: `Component <C>: variation "<V>" conflicts with core prop
"<P>": <причина>.` `import:plasma` проверяет конфиг plasma тем же способом.

Генератор и ds-service могут проверять по разным версиям меты: ds-service — по выбранному ДС релизу Core,
генератор — по пакету, против которого реально собирается код. Это допустимо: генератор — последняя проверка
перед сборкой, и его ошибка — ровно то, что сломалось бы у потребителя.

### 7. Канал `labelPlacement` у компонентов со встроенным `TextField`

`Select`, `Combobox`, `Autocomplete` объявляют `runtimeProps.labelPlacement` (`@styleValues none outer inner`,
`@styleDefault outer`), тип пропа `labelPlacement` — `string`, и передают канал встроенному `TextField`; без канала
поведение прежнее. Размер иконки `Hint` у `TextField` (`!isInnerLabel || size === 'xs'`) — не поведение подписи:
на размерах кроме `xs` иконка `s` и без подписи; это размер иконки по имени стиля, он уходит в задачу про иконки.

Прежнее поведение — данными: сиды `Select`, `Combobox`, `Autocomplete` получают через `seed-overrides.json`
значение пересечения `size: xs` + `labelPlacement: inner` → `labelPlacement: none` (вариация `labelPlacement` у
всех трёх в сидах есть). Существующие дизайн-системы — отдельной задачей, как у `TextField`
(`split-web-runtime-props`, решение 11).

## Риски / Компромиссы

- [В черновиках стендов есть вариации, нарушающие правило] → после импорта новой меты они станут блокирующими
  проблемами. Перед импортом — read-only запрос по dev и prod (задача); найденное исправляет владелец ДС.
- [Type checker зависит от формы типов ядра] → поле опционально, ненайденный конфиг — предупреждение;
  тесты на `TextField`, `Select` (пустые базовые вариации), `Slider` (объединение), `Tabs` (конфиги по appearance),
  `Steps` (фабрика).
- [Сотни атрибутов HTML в описании] → только имя и вид для `other`, одна строка `jsonb` на компонент релиза. Мета плагина превью встраивается в бандл целиком: `coreProps` добавляют около 35 КБ в gzip.
- [Правило наследует ошибки типов ядра: тип, схлопнутый в `never` (`Slider.labelPlacement`), отклонит корректные
  стили] → тест вида пропа в `generate-api-meta` фиксирует такие случаи; тип `Slider` чинится в ядре.
- [Правило не ловит скрытое поведение пропсов-строк] → записано ограничением и соглашением для ядра; известные
  случаи — в отдельной задаче.

## План миграции

1. Ядро: каналы `Select`, `Combobox`, `Autocomplete`, тип `Slider`; публикация новой `-dev` версии (новая мета
   требует новой версии ядра — импорт той же версии с другой метой отклоняется); `js/cli` поднимает зависимость и
   minor-версию.
2. ds-service вместе с `split-web-runtime-props` (`V34`, `V35`): импорт, проверки; клиент и frontend-kt.
3. Read-only запрос по dev и prod.
4. Импорт новой меты на стенды.

Откат: колонка `core_props` и её данные остаются — старый образ их не читает. Удалять колонку нельзя: запись `V35`
остаётся в истории Flyway, и после повторной выкладки новой версии проверка, отчёт и импорт релиза Core упали бы на
отсутствующей колонке. `runtime-props-collision-guard.sql` только объясняет это и ничего не меняет. Клиент и MCP с новыми кодами
остаются совместимыми — коды просто не приходят.
