## ADDED Requirements

### Requirement: Аргументы story Steps, Select, Combobox, InformationWrapper, TextFieldGroup, Tabs и SegmentGroup
Аргументы перечисленных story SHALL доходить до ядра теми пропсами, которые они обозначают, а значения по умолчанию SHALL давать вид story Storybook sdds-serv.

- Steps и StepItem: аргумент `loading` SHALL передаваться ядру как `hasLoader`; аргумент `completedSteps` (по умолчанию 0) SHALL делать первые шаги пройденными, следующий — активным; при `completedSteps` не меньше числа шагов пройдены все. StepItem при `completedSteps = 0` SHALL рисовать один шаг, при большем — пройденные шаги и активный. Число шагов SHALL ограничиваться 20 до построения списка шагов: у Steps `quantity`, у StepItem `completedSteps + 1`. Шаги StepItem SHALL быть интерактивными, как в Steps, чтобы в превью действовали цвета состояния `hovered`. Аргумент `disabled` SHALL действовать на все шаги и после смены других аргументов (`completedSteps`, `quantity` и других).
- Select (все истории), Combobox (все истории), InformationWrapper: текст подсказки SHALL передаваться ядру только при `hasHint = true`.
- TextFieldGroup: аргументы `label` (по умолчанию пусто), `labelPlacement` (`outer`, `inner`) и `hasChips` (по умолчанию `false`) SHALL передаваться каждому полю группы, но не корню группы.
- Tabs: аргумент `labels` SHALL задавать подписи вкладок через запятую; подписи повторяются по кругу до `itemQuantity`; неактивной SHALL оставаться третья вкладка.
- SegmentGroup: аргумент `counterView` SHALL задавать вид счётчика в пунктах, по умолчанию `positive`.

#### Scenario: Загрузка Steps
- **WHEN** payload Steps содержит `example.props.loading = true`
- **THEN** активный шаг MUST отображать индикатор загрузки

#### Scenario: Пройденные шаги
- **WHEN** payload Steps содержит `example.props.completedSteps = 2`
- **THEN** первые два шага MUST иметь статус `completed`, третий — `active`

#### Scenario: Пройденный шаг StepItem
- **WHEN** payload StepItem содержит `example.props.completedSteps = 1`
- **THEN** превью MUST показывать пройденный шаг с линией и активный шаг

#### Scenario: Большое число шагов
- **WHEN** payload StepItem содержит `example.props.completedSteps = 1000000000`, или payload Steps — `example.props.quantity = 1000000000`
- **THEN** превью MUST отрисовать 20 шагов без ошибки отрисовки

#### Scenario: Наведение на шаг StepItem
- **WHEN** пользователь наводит курсор на пройденный шаг в превью StepItem
- **THEN** шаг MUST получить состояние `hovered`, как в превью Steps

#### Scenario: Неактивные шаги после смены аргумента
- **WHEN** в превью StepItem включён `disabled`, а `completedSteps` меняется с 1 на 2
- **THEN** все шаги MUST оставаться неактивными, без состояния `hovered`

#### Scenario: Подсказка выключена
- **WHEN** payload Select содержит `example.props.hasHint = false`
- **THEN** поле MUST отображаться без подсказки

#### Scenario: Подписи и чипы в TextFieldGroup
- **WHEN** payload TextFieldGroup содержит `label = "Подпись"`, `labelPlacement = "outer"` и `hasChips = true`
- **THEN** каждое поле группы MUST отображать подпись снаружи и чипы

#### Scenario: Текст вкладок
- **WHEN** payload Tabs содержит `itemQuantity = 2` и `labels = "Один, Очень длинная подпись вкладки"`
- **THEN** вкладки MUST отображать подписи «Один» и «Очень длинная подпись вкладки»

#### Scenario: Значения по умолчанию
- **WHEN** story отображается без изменённых аргументов
- **THEN** вид MUST совпадать со story Storybook sdds-serv того же компонента
