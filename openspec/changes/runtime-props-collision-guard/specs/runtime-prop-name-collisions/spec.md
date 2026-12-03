## ADDED Requirements

### Requirement: Правило допустимости вариации по типу пропа ядра

Вариация web-компонента SHALL проверяться по пропу корня ядра с тем же именем (точное сравнение технического
имени вариации после `trim`). Вариация MUST считаться допустимой, если пропа с таким именем нет, если имя —
ключ `runtimeProps` компонента, или если вид пропа `string`. При виде `literals` каждый стиль вариации MUST быть
литералом пропа. При виде `boolean` вариация MUST быть флаговой (единственный стиль `true`) или не иметь стилей.
При виде `other` вариация MUST считаться нарушением. Проп, ни одно объявление которого не лежит в пакете ядра,
MUST иметь вид `other` независимо от типа. Компонент без описания пропсов ядра MUST NOT проверяться.
Правило SHALL вычисляться функцией `web-mapping` в `js/cli` и доменной функцией ds-service с одинаковым
результатом на общей таблице примеров.

#### Scenario: Проп-строка

- **WHEN** у `Select` вариация `view` со стилями `default`, `accent`, а проп ядра `view` объявлен в ядре как `string`
- **THEN** вариация допустима

#### Scenario: Перечисление со стилями из списка

- **WHEN** у `ButtonGroup` вариация `orientation` со стилями `horizontal`, `vertical`, а проп ядра —
  `'horizontal' | 'vertical'`
- **THEN** вариация допустима

#### Scenario: Перечисление со стилем вне списка

- **WHEN** у `Progress` нет ключа `runtimeProps` `labelPlacement`, а вариация `labelPlacement` имеет стили `top` и
  `compact`
- **THEN** нарушение по пропу `labelPlacement`, стиль вне списка — `compact`

#### Scenario: Ключ runtimeProps

- **WHEN** у `TextField` есть ключ `runtimeProps` `labelPlacement`, а вариация `labelPlacement` имеет стиль `floating`
- **THEN** вариация допустима

#### Scenario: Булев проп

- **WHEN** проп ядра `readOnly` булев
- **THEN** флаговая вариация `readOnly` допустима, а вариация `readOnly` со стилями `on` и `off` — нарушение

#### Scenario: Атрибут HTML

- **WHEN** у вариации имя `title`, а проп `title` объявлен только в типах React
- **THEN** нарушение по пропу `title`

#### Scenario: Сиды

- **WHEN** правило применяется ко всем вариациям `component-seeds.json` по мете пакета ядра из `js/cli`
- **THEN** нарушений нет

### Requirement: API-мета описывает пропсы корня ядра

`generate-api-meta` SHALL добавлять компоненту меты поле `coreProps`: по каждому пропу корня ядра имя, вид
(`string`, `literals`, `boolean`, `other`) и у `literals` список литералов без дублей в порядке объявления в
исходнике типа. Конфиг ядра компонента MUST выбираться
так же, как его выбирает генератор (`coreConfigExportName` манифеста, иначе `<camelName>Config`); у компонента с
конфигами по appearance пропсы MUST объединяться по всем конфигам; у объединения пропсов корня MUST учитываться
пропсы всех веток. Если конфиг не найден, поле MUST отсутствовать, а генератор меты MUST печатать предупреждение и
завершаться успешно. Импорт API-меты SHALL принимать мету без `coreProps`.

#### Scenario: Пропсы Select

- **WHEN** мета собирается по пакету ядра, у которого базовые `variations` `Select` пустые
- **THEN** у `Select` в `coreProps` есть `view` и `size` вида `string` и `title` вида `other`

#### Scenario: Объединение пропсов Slider

- **WHEN** пропсы корня `Slider` — объединение типов
- **THEN** в `coreProps` есть `orientation` и `pointerSize` вида `literals`, у `pointerSize` ровно три значения без
  дублей

#### Scenario: Порядок литералов

- **WHEN** проп `Progress.labelPlacement` объявлен как `'top' | 'left' | 'none'`
- **THEN** в `coreProps` его значения `top`, `left`, `none` в этом порядке

#### Scenario: Конфиг не найден

- **WHEN** у компонента меты нет конфига ядра
- **THEN** у компонента нет `coreProps`, печатается предупреждение, мета записывается

### Requirement: Релиз Core хранит описание пропсов

Импорт API-меты SHALL сохранять `coreProps` по компоненту в снимке создаваемого релиза Core. Релиз без описания MUST
оставаться валидным, и правило для его компонентов MUST NOT применяться.

#### Scenario: Импорт новой меты

- **WHEN** администратор импортирует мету новой версии ядра с `coreProps`
- **THEN** снимок релиза хранит описание пропсов `Progress` с литералами `labelPlacement`

#### Scenario: Старый релиз

- **WHEN** дизайн-система выбрала релиз Core без описания пропсов
- **THEN** запись вариаций и стилей правилом не проверяется

### Requirement: Запись, нарушающая правило, отклоняется

Любая операция ds-service, меняющая имя вариации, имя стиля или набор стилей вариации (ручки вариаций и стилей,
операции вариации и значений вариации редактора, MCP и ИИ-чата, импорт конфигурации компонента) SHALL после записи проверять затронутые вариации по релизу Core, выбранному
дизайн-системой, и при нарушении отклоняться ответом `422` с кодом `VARIATION_CORE_PROP_CONFLICT` и объектом
`details` (`variation`, `coreProp`, `kind`, `styles`, `allowed`). Отклонённая операция MUST NOT изменять данные.
Создание компонентов дизайн-системы из сидов MUST NOT отклоняться правилом: нарушение в сидах MUST проявляться
проблемой отчёта совместимости.

#### Scenario: Ось с занятым именем

- **WHEN** в редакторе у `Progress` добавляют вариацию `title` со значениями `a`, `b`
- **THEN** ответ `422 VARIATION_CORE_PROP_CONFLICT` с `details.coreProp = "title"`, вариация не создана

#### Scenario: Стиль вне перечисления

- **WHEN** у вариации `Progress.labelPlacement` со стилями `top`, `left` добавляют стиль `compact`
- **THEN** ответ `422 VARIATION_CORE_PROP_CONFLICT` с `details.styles = ["compact"]` и
  `details.allowed = ["top", "left", "none"]`, стиль не создан

#### Scenario: Второй стиль у флага булева пропа

- **WHEN** у `TextField`, где проп ядра `readOnly` булев, у флаговой вариации `readOnly` добавляют стиль `soft`
- **THEN** ответ `422 VARIATION_CORE_PROP_CONFLICT`, стиль не создан

#### Scenario: Создание из сидов по новому релизу

- **WHEN** выбранный по умолчанию релиз Core делает вариацию сидов нарушением, и пользователь создаёт дизайн-систему
- **THEN** дизайн-система создаётся, а отчёт совместимости содержит проблему `CORE_VARIATION_PROP_CONFLICT`

#### Scenario: Допустимая запись

- **WHEN** у `Progress` создают вариацию `size` со стилем `xl`
- **THEN** вариация создаётся как раньше

### Requirement: Отчёт совместимости показывает нарушения вариаций

Отчёт совместимости релиза Core SHALL содержать блокирующую проблему `CORE_VARIATION_PROP_CONFLICT` уровня
вариации для каждой существующей вариации, нарушающей правило по проверяемому релизу: место проблемы MUST
содержать `variationId` и `variationName`, проблема — `details` как у ошибки записи, `issueId` — 
`variation:<id>:CORE_VARIATION_PROP_CONFLICT`, `allowedActions` — пустой список.

#### Scenario: Релиз отклоняет существующую вариацию

- **WHEN** у дизайн-системы есть вариация `Progress.title`, а проверяется релиз с описанием пропсов
- **THEN** отчёт содержит блокирующую проблему `CORE_VARIATION_PROP_CONFLICT` по этой вариации с
  `details.coreProp = "title"`

### Requirement: Генератор и импорт plasma отказываются от нарушения

Веб-генератор SHALL завершаться ошибкой до записи файлов компонента, если вариация компонента нарушает правило по
мете установленного пакета ядра; сообщение MUST называть компонент, вариацию, проп ядра и причину (стили вне
списка, булев проп, занятое имя). `npm run import:plasma` SHALL выполнять ту же проверку для конфига plasma и
останавливать импорт.

#### Scenario: Генерация с нарушением

- **WHEN** в выгрузке дизайн-системы у `Progress` вариация `labelPlacement` со стилем `compact`
- **THEN** генерация завершается ошибкой с `Progress`, `labelPlacement` и `compact`, файлы компонента не записаны

#### Scenario: Импорт plasma с нарушением

- **WHEN** конфиг plasma задаёт вариацию с именем атрибута HTML
- **THEN** `import:plasma` останавливается с той же ошибкой

### Requirement: Канал labelPlacement у компонентов со встроенным TextField

Ядро SHALL объявлять у `Select`, `Combobox` и `Autocomplete` ключ `runtimeProps` `labelPlacement`
(`@styleType enum`, `@styleValues none outer inner`, `@styleDefault outer`) с публичным типом пропа
`labelPlacement` `string` и передавать канал встроенному `TextField`. С каналом поведение подписи MUST задаваться
только им и MUST NOT зависеть от имени стиля `size`; без канала поведение MUST совпадать с прежним.

#### Scenario: Select с каналом на xs

- **WHEN** `Select` с `size: xs` получает `_runtimeProps.labelPlacement = "inner"`
- **THEN** внутренняя подпись рисуется

#### Scenario: Select без канала на xs

- **WHEN** `Select` с `size: xs` и `labelPlacement="inner"` рендерится без канала
- **THEN** внутренняя подпись не рисуется, как до изменения

### Requirement: Прежнее поведение подписи сохраняется данными

Сиды SHALL содержать у `Select`, `Combobox` и `Autocomplete` значение пересечения `size: xs` + `labelPlacement: inner`
→ `labelPlacement: none`, заданное через `seed-overrides.json`.

#### Scenario: Новая дизайн-система

- **WHEN** создаётся дизайн-система из сидов и генерируется пакет
- **THEN** `Autocomplete` с `size: xs` и `labelPlacement="inner"` не рисует подпись
