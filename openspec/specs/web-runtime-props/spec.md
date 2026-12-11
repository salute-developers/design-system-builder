# web-runtime-props Specification

## Purpose
Рантайм-пропсы web-компонентов: значения свойств `enum`, которые генератор и превью передают в компонент через служебный канал `_runtimeProps`, а не CSS-переменными.

## Requirements
### Requirement: Генератор разделяет CSS-свойства и рантайм-пропсы

Веб-генератор SHALL выводить значения свойств типа `enum` только в файл обёртки компонента
(`<Component>.ts` или `<Component>.tsx` по шаблону), а значения остальных типов — только в файлы
конфига `<Component>.config.ts` и `<Component>.<appearance>.config.ts`.

#### Scenario: Рантайм-проп не попадает в конфиг

- **WHEN** у значения вариации `labelPlacement: outer` задано свойство `enum` `labelPlacement: none`
- **THEN** конфиги `TextField` MUST NOT содержать значение `none` и CSS-переменную для свойства `labelPlacement`
- **THEN** `TextField.ts` MUST содержать правило `{ when: { labelPlacement: 'outer' }, props: { labelPlacement: 'none' } }`

#### Scenario: CSS-свойство не попадает в правила

- **WHEN** у того же значения вариации задано свойство `dimension` `height: 500px`
- **THEN** значение MUST быть выведено в `variations.labelPlacement.outer` конфига
- **THEN** правила в файле обёртки MUST NOT содержать `height`

#### Scenario: Недопустимое сохранённое значение

- **WHEN** сохранённое значение `enum` не входит в список значений из API-меты
- **THEN** генератор MUST NOT выводить его в правила
- **THEN** генератор MUST вывести предупреждение с компонентом, свойством и значением

### Requirement: Пересечения вариаций выводятся в intersections

Веб-генератор SHALL выводить CSS-свойства пересечения вариаций в раздел `intersections` конфига в
формате движка ядра. Разделы исходника конфига SHALL идти в порядке `defaults`, `invariants`,
`variations`, `intersections`: в css-сборках каскад задаёт порядок в исходнике.

#### Scenario: Пересечение с CSS и рантайм-пропом

- **WHEN** на пересечении `size: xs` + `labelPlacement: outer` заданы `height: 500px` и `labelPlacement: none`
- **THEN** конфиг MUST содержать элемент `{ size: 'xs', labelPlacement: 'outer', style }`, где `style` задаёт `${tokens.height}: 500px;`
- **THEN** файл обёртки MUST содержать правило `{ when: { size: 'xs', labelPlacement: 'outer' }, props: { labelPlacement: 'none' } }`

#### Scenario: Пересечение только с рантайм-пропами

- **WHEN** на пересечении заданы только свойства `enum`
- **THEN** элемент `intersections` для него MUST NOT быть выведен

#### Scenario: Нет пересечений с CSS

- **WHEN** ни одно пересечение не содержит CSS-свойств
- **THEN** раздел `intersections` MUST NOT быть выведен

#### Scenario: Флаговая вариация в пересечении

- **WHEN** пересечение включает флаговую вариацию `pilled`
- **THEN** её значение в `intersections` и в `when` MUST быть `true`

#### Scenario: Флаг включён по умолчанию

- **WHEN** флаговая вариация `pilled` включена по умолчанию, а правило задано для `pilled: true`
- **THEN** `defaults` конфига MUST содержать `pilled: true` булевым значением
- **THEN** правило MUST применяться и к `<Component pilled />`, и к `<Component />`

#### Scenario: Значения цветовой схемы из view

- **WHEN** у оформления назначена роль цветовой схемы, и выгрузка `components fetch` содержит запись корневого `view` со стилем `accent` в `binding` и CSS-свойствами, а у `variations` с `binding` `size: xs` — запись `view` со стилем `accent` и `labelPlacement: none` (ключи записей — `authoredId` значений, не имена стилей)
- **THEN** CSS стиля `accent` MUST попасть в `variations` конфига
- **THEN** файл обёртки MUST содержать правило `{ when: { size: 'xs', view: 'accent' }, props: { labelPlacement: 'none' } }`

### Requirement: Порядок перекрытия: инвариант, вариации, пересечения

Движок, генератор, инспектор и превью SHALL использовать согласованный порядок перекрытия инвариантов, вариаций и пересечений.

#### Scenario: Ядро, генератор, инспектор или превью применяют источники значения свойства

- **WHEN** ядро, генератор, инспектор или превью применяют источники значения свойства
- **THEN** Движок ядра, генератор, инспектор, превью и правила рантайм-пропсов SHALL использовать один порядок
перекрытия, в котором более поздний источник перекрывает более ранний: сначала инвариант, затем
значения вариаций в порядке дерева «Структуры» (вариации в порядке модели, вариация с ролью цветовой
схемы последней), затем пересечения по возрастанию числа членов, при равенстве — по ключу членов
(строки `<имя вариации в конфигурации>=<имя стиля>`, отсортированные и соединённые через `|`,
сравнение посимвольно по кодовым единицам UTF-16). Порядок движка включается настройкой конфига
`options.invariantsFirst: true`: с ней движок ядра SHALL накладывать стили корня в порядке `base`, `invariants`,
статические и динамические стили вариаций, `intersections`, `responsive`. Без настройки движок MUST сохранять
прежний порядок (`base`, вариации, `intersections`, `responsive`, `invariants`), чтобы конфиги, написанные
вручную, вели себя как до изменения. В css-сборке порядок задаёт порядок разделов в исходнике конфига.
Генератор SHALL выводить первым разделом каждого конфига компонента блок `options` с `invariantsFirst: true` и
MUST NOT выводить в нём `intersectionsByComponentProps`: список ключей объявляет базовый конфиг ядра (требование
«Движок сопоставляет пересечения по пропсам компонента»). Обёртки пакета SHALL брать `component` из ядра, отдельного
модуля движка в пакете нет. Генератор SHALL выводить в этом порядке разделы конфига, ключи `variations`, элементы
`intersections` и правила: правило инварианта (`when: {}`) первым. Плагин превью SHALL ставить тот же блок `options` в
конфигах связанных компонентов. `resolveRuntimeProps` SHALL применять правила по порядку, и более позднее
сработавшее правило SHALL перекрывать раннее.

#### Scenario: Вариация перекрывает инвариант

- **WHEN** инвариант задаёт `labelPlacement: outer`, а вариация `size: xs` — `inner`
- **THEN** при `size="xs"` MUST получиться `inner`, при `size="m"` — `outer` — в пакете, в превью и в инспекторе

#### Scenario: Пересечение перекрывает инвариант и вариацию

- **WHEN** инвариант задаёт `labelPlacement: outer`, вариация `size: xs` — `inner`, пересечение `size: xs` + `view: accent` — `none`
- **THEN** при `size="xs" view="accent"` MUST получиться `none`
- **THEN** правило инварианта MUST быть первым в `rules`

#### Scenario: CSS инварианта под вариацией

- **WHEN** `height` задан на инварианте и на стиле `size: xs`
- **THEN** при `size="xs"` MUST действовать `height` стиля в styled-components-, emotion- и css-сборках
- **THEN** раздел `invariants` MUST стоять в исходнике конфига перед `variations`

#### Scenario: Настройки движка в options конфига

- **WHEN** генератор собирает пакет
- **THEN** каждый `*.config.ts` MUST начинаться с блока `options` с `invariantsFirst: true`
- **THEN** блок `options` MUST NOT содержать `intersectionsByComponentProps`
- **THEN** обёртки компонентов MUST импортировать `component` из ядра, файла `src/components/engine.ts` MUST NOT быть

#### Scenario: Конфиг без настройки порядка

- **WHEN** конфиг, написанный вручную, задаёт `height` на инварианте и на стиле `size: xs` и не задаёт `options.invariantsFirst`
- **THEN** при `size="xs"` в styled-components- и emotion-сборках MUST действовать `height` инварианта, как до изменения

#### Scenario: Пересечение перекрывает вариацию

- **WHEN** инварианта нет, вариация `size: xs` задаёт `inner`, пересечение `size: xs` + `view: accent` — `none`
- **THEN** при `size="xs" view="accent"` MUST получиться `none`
- **THEN** при `size="xs" view="default"` MUST получиться `inner`

#### Scenario: Цветовая схема последней среди вариаций

- **WHEN** вариация `size: xs` задаёт `inner`, а вариация `view: accent` — `none`
- **THEN** при `size="xs" view="accent"` MUST получиться `none`
- **THEN** ключ `view`, у которого роль цветовой схемы, MUST быть последним среди ключей `variations` конфига

#### Scenario: Пересечения равной длины

- **WHEN** пересечения `size: xs` + `view: accent` и `labelPlacement: outer` + `size: xs` задают разные значения и оба сработали
- **THEN** MUST действовать значение пересечения с большим ключом членов (`labelPlacement=outer|size=xs` < `size=xs|view=accent`, действует второе)
- **THEN** результат MUST NOT зависеть от порядка хранения пересечений

#### Scenario: Пакет и инспектор совпадают

- **WHEN** общая фикстура примеров из `js/cli` разрешается `resolveSelectedProps` клиента и правилами генератора
- **THEN** значения рантайм-пропсов MUST совпадать для каждого сочетания фикстуры

### Requirement: Обёртка компонента передаёт рантайм-пропсы в ядро

Если в API-мете компонента есть рантайм-проп, файл обёртки SHALL оборачивать каждый результат
`component(...)` в `withRuntimeProps` ядра с ключами из API-меты, картой правил и
`mergedConfig.defaults`. Для ключа без сработавшего правила обёртка SHALL передавать значение
одноимённой вариации, если оно входит в список, иначе `default` из меты. `withRuntimeProps` SHALL
пробрасывать `ref` и сохранять тип компонента.

#### Scenario: Значение вариации и поведение различаются

- **WHEN** потребитель рендерит `<TextField size="xs" labelPlacement="outer" />`
- **WHEN** для пересечения `size: xs` + `labelPlacement: outer` задано `labelPlacement: none`
- **THEN** ядро MUST получить `_runtimeProps.labelPlacement === 'none'`
- **THEN** корневой элемент MUST получить вариацию `labelPlacement="outer"` и CSS пересечения

#### Scenario: Ключ без правила

- **WHEN** ни одно правило не сработало, а потребитель передал `labelPlacement="inner"`
- **THEN** ядро MUST получить `_runtimeProps.labelPlacement === 'inner'`
- **WHEN** у компонента нет одноимённой вариации или её значение вне списка
- **THEN** ядро MUST получить `default` из меты

#### Scenario: Обёртка без значений в конфигурации

- **WHEN** в API-мете `TextField` есть рантайм-проп, а в конфигурации нет ни одного значения `enum`
- **THEN** файл обёртки MUST содержать `withRuntimeProps` с пустыми правилами

#### Scenario: Значения по умолчанию участвуют в сопоставлении

- **WHEN** потребитель не передал `size` или передал `size=""`, а `defaults.size` сведённого конфига равен `xs`
- **THEN** правило с `when: { size: 'xs' }` MUST примениться

#### Scenario: Значение потребителя перекрывает вычисленное

- **WHEN** потребитель передал `_runtimeProps={{ labelPlacement: 'outer' }}`
- **THEN** ядро MUST получить `outer` независимо от правил

#### Scenario: Значение потребителя вне списка

- **WHEN** потребитель передал `_runtimeProps={{ labelPlacement: 'left', unknown: 'x' }}`
- **THEN** ядро MUST получить `labelPlacement`, вычисленный по правилам, и MUST NOT получить `unknown`

#### Scenario: Ключи прототипа не считаются ключами спецификации

- **WHEN** правило задаёт `props: { toString: 'outer' }`, а в `keys` спецификации только `labelPlacement`
- **THEN** правило MUST NOT добавить `toString` в результат и MUST NOT выбросить ошибку

#### Scenario: Ref и тип сохраняются

- **WHEN** ручной шаблон `Mask` оборачивает сгенерированный `TextField` и передаёт `ref`
- **THEN** `ref` MUST указывать на элемент ядра, а сборка типов пакета MUST проходить

#### Scenario: Компонент без рантайм-пропа в API не меняется

- **WHEN** в API-мете компонента нет рантайм-пропа
- **THEN** файл обёртки MUST совпадать с выводом без этого изменения и MUST NOT импортировать `withRuntimeProps`

#### Scenario: Шаблоны обёртки

- **WHEN** компонент с рантайм-пропом генерируется одиночным, условным, дженерик, дженерик-условным шаблоном, обёрткой оформлений или шаблоном пустого компонента
- **THEN** каждый `appearance` MUST получить свои правила и свой `withRuntimeProps`
- **THEN** дженерик-компонент MUST сохранить параметр типа элемента списка

#### Scenario: Ручной шаблон

- **WHEN** у компонента с ручным шаблоном `templates/<X>/<X>.ts(x)` есть рантайм-проп в API-мете
- **THEN** генератор MUST скопировать шаблон без правил и MUST вывести предупреждение

### Requirement: buildRuntimeRules в web-mapping работает на простых данных

Модуль `web-mapping` SHALL экспортировать `buildRuntimeRules`, принимающую простые данные и
возвращающую собственный тип правила; функция SHALL NOT зависеть от Node.js, классов генератора и
ядра.

#### Scenario: Проверка модуля

- **WHEN** выполняется проверка `tsconfig.web-mapping.json`
- **THEN** `buildRuntimeRules` MUST проходить её без `types` Node.js и без импорта `@salutejs/plasma-new-hope`

### Requirement: Движок сопоставляет пересечения по пропсам компонента

Базовый конфиг компонента в ядре SHALL объявлять в `options.intersectionsByComponentProps` список вариаций, которые раскладка не передаёт главному корневому элементу (у `TextField` — `['chipView']`).

#### Scenario: Движок сопоставляет пересечения с пропсами компонента

- **WHEN** движок сопоставляет пересечения с пропсами компонента
- **THEN** Базовый конфиг компонента в ядре SHALL объявлять в `options.intersectionsByComponentProps` список вариаций, которые
раскладка не передаёт главному корневому элементу (у `TextField` — `['chipView']`). `mergeConfig` SHALL сводить
`options` по ключам: ключ конфига пользователя перекрывает ключ базового конфига, остальные ключи базового сохраняются.
Со списком движок ядра SHALL сравнивать пару элемента `intersections` с ключом из списка со значением корня, а если
раскладка этот проп корню не передала (ключа нет) — с пропом компонента, сведённым с `defaults`; пропсы компонента
передаются через контекст, отдельный для каждого конфига. Пару с ключом вне списка движок MUST сравнивать только со
значением корня. Без списка (пустой список или значение не массив, в том числе прежнее `true`) движок MUST
сопоставлять пересечения только с пропсами корня. Контекст MUST создаваться, только если в конфиге есть пересечение
с ключом из списка. Без `options.invariantsFirst` шаблон стилей корня MUST совпадать с прежним байт в байт:
порядок, CSS и хеши классов emotion — как до изменения. Порядок применения стилей — по требованию «Порядок
перекрытия: инвариант, вариации, пересечения».

#### Scenario: Вариация не передаётся корню

- **WHEN** конфиг `TextField` содержит пересечение `size: xs` + `chipView: secondary`
- **WHEN** компонент отрендерен с `size="xs" chipView="secondary"`
- **THEN** стиль пересечения MUST быть применён в styled-components-, emotion- и css-сборках

#### Scenario: Список ядра сохраняется после слияния

- **WHEN** сгенерированный конфиг `TextField` задаёт `options: { invariantsFirst: true }` и сводится `mergeConfig` с базовым конфигом ядра
- **THEN** сведённый конфиг MUST содержать и `invariantsFirst: true`, и `intersectionsByComponentProps: ['chipView']`

#### Scenario: Второй корень получает только свои пропсы

- **WHEN** `TextField` с чипами отрендерен с `size="xs" view="default"`, а конфиг содержит пересечение `size: xs` + `view: default`
- **THEN** стиль пересечения MUST применяться к главному корню и MUST NOT применяться к обёртке чипа, которой раскладка передаёт только `chipView`

#### Scenario: Раскладка не передала проп вне списка

- **WHEN** конфиг `TextField` содержит пересечение `size: m` + `hintView: default`, а поле отрендерено без `hintText`, поэтому раскладка не передаёт корню `hintView`
- **THEN** стиль пересечения MUST NOT применяться

#### Scenario: Значение, вычисленное раскладкой

- **WHEN** пересечение `Tabs` задаёт `pilled: false`, а это значение подставляет раскладка, и потребитель его не передаёт
- **THEN** стиль пересечения MUST применяться, как до изменения

#### Scenario: Корень получил другое значение

- **WHEN** конфиг содержит пересечение `size: m` + `readOnly: true` у `TextField`, потребитель передал `disabled readOnly`, а раскладка отдала корню вычисленное `readOnly={false}`
- **THEN** стиль пересечения MUST NOT применяться: значение корня важнее пропа компонента

#### Scenario: Конфиг без списка

- **WHEN** базовый конфиг ядра не объявляет `options.intersectionsByComponentProps`, а конфиг содержит пересечение по пропу, который раскладка не передаёт корню
- **THEN** стиль пересечения MUST NOT применяться, как до изменения

#### Scenario: Вложенные компоненты не читают чужие пропсы

- **WHEN** корень компонента A отрисован внутри поддерева компонента B
- **THEN** пересечения A MUST сопоставляться с пропсами A

### Requirement: Канал _runtimeProps в ядре TextField

`TextField` ядра SHALL принимать служебный проп `_runtimeProps` (JSDoc `@internal`, без описания в документации компонента и в опубликованных `.d.ts`; его передаёт обёртка `withRuntimeProps`; тип значений `TextFieldRuntimeProps` остаётся экспортированным) с ключом `labelPlacement` со значениями `none`, `outer`, `inner`.

#### Scenario: TextField получает рантайм-пропсы через канал ядра

- **WHEN** TextField получает рантайм-пропсы через канал ядра
- **THEN** `TextField` ядра SHALL принимать служебный проп `_runtimeProps` (JSDoc `@internal`, без описания в документации
компонента и в опубликованных `.d.ts`; его передаёт обёртка `withRuntimeProps`; тип значений `TextFieldRuntimeProps`
остаётся экспортированным) с ключом `labelPlacement` со значениями `none`, `outer`,
`inner`. Если ключ передан, поведение подписи SHALL определяться только им, без зависимости от
`size`; если ключ не передан, поведение SHALL оставаться прежним. Корневой элемент SHALL получать
значение вариации, классы раскладки — значение поведения.

#### Scenario: none при вариации outer

- **WHEN** `TextField` получает `labelPlacement="outer"`, `_runtimeProps={{ labelPlacement: 'none' }}` и `label`
- **THEN** подпись MUST NOT отображаться ни снаружи, ни внутри
- **THEN** корневой элемент MUST получить вариацию `outer`

#### Scenario: inner на xs через канал

- **WHEN** `TextField` получает `size="xs"` и `_runtimeProps={{ labelPlacement: 'inner' }}`
- **THEN** внутренняя подпись MUST отображаться

#### Scenario: Без канала поведение прежнее

- **WHEN** `TextField` получает `size="xs" labelPlacement="inner"` без `_runtimeProps`
- **THEN** внутренняя подпись MUST NOT отображаться, как до изменения

