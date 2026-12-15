## ADDED Requirements

### Requirement: Шаблоны отступов содержимого Button
Шаблоны `buttonLeftContentMargin` и `buttonRightContentMargin` компонента Button во всех конфигурациях `web-adapter.json` MUST давать после подстановки четыре значения в порядке `margin` ядра, как в конфиге sdds-serv: левый — `0 $1 0 -0.125rem`, правый — `0 -0.125rem 0 $1`.

#### Scenario: Отступ иконки слева
- **WHEN** у Button значение `iconMargin` равно `0.375rem`
- **THEN** подстановка шаблона `buttonLeftContentMargin` даёт `0 0.375rem 0 -0.125rem`

#### Scenario: Отступ иконки справа
- **WHEN** у Button значение `iconMargin` равно `0.375rem`
- **THEN** подстановка шаблона `buttonRightContentMargin` даёт `0 -0.125rem 0 0.375rem`

### Requirement: Шаблоны составных отступов компонентов сидов
Составные значения отступов, которые в сидах задаются одним числом, MUST иметь в `web-adapter.json` шаблон конфигурации `default`, дающий после подстановки форму значения конфига sdds-serv: Badge `padding` и `paddingIconOnly`, Chip и Counter `padding` — `0 $1`; EmptyState `padding` — `$1 1rem 1rem 1rem` (с шаблонами по значению размеров `m`, `s`, `xs`), `iconMargin` и `descriptionMargin` — `0 0 $1 0`, `buttonMargin` — `$1 0 0 0`; LinkButton `linkButtonPadding` и `linkButtonTextPadding` — `$1 0`, `linkButtonLeftContentMargin` — `0 $1 0 0`, `linkButtonRightContentMargin` и `linkButtonAdditionalContentMargin` — `0 0 0 $1` (с шаблонами по значению размера `xxs` для отступов содержимого); Slider `textFieldPadding` — `$1 1rem $1 1rem`.

#### Scenario: Горизонтальный отступ Badge
- **WHEN** у Badge значение `padding` равно `0.5625rem`
- **THEN** подстановка шаблона даёт `0 0.5625rem`, а не `0.5625rem` со всех сторон

#### Scenario: Отступ EmptyState по размеру
- **WHEN** у EmptyState стиль `size=xs` и значение `padding` равно `1rem`
- **THEN** выбранный шаблон даёт `1rem 0.625rem 0.5rem 0.625rem`, как `padding` размера `xs` в sdds-serv
