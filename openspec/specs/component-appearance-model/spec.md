# component-appearance-model Specification

## Purpose
Модель оформления компонента: объявленные оси и значения вариаций, свойства, состояния и правила целостности конфигурации.
## Requirements
### Requirement: Variation axis declaration belongs to the appearance

`ds-service` SHALL store the declaration of variation axes — which axes a component style exposes,
in which order, with which declared values and which default — as a fact of the appearance, not
of the component and not of the design system.

#### Scenario: Порядок осей принадлежит стилю

- **WHEN** two appearances of the same component declare the same axes in different order
- **THEN** each appearance MUST keep its own order
- **THEN** the order MUST be expressed by an explicit position, not by row order of a query

#### Scenario: Состав осей принадлежит стилю

- **WHEN** one appearance of a component declares axes `(size)` and another declares `(size, view)`
- **THEN** the first appearance MUST NOT expose the axis `view`
- **THEN** the axes of an appearance MUST come from its declaration, not from which styles exist in the design system

#### Scenario: Дефолт оси принадлежит стилю

- **WHEN** two appearances of the same component declare a different default value for the same axis
- **THEN** both defaults MUST be stored
- **THEN** writing the default of one appearance MUST NOT change the default of another
- **THEN** the design-system-wide default flag on a style MUST NOT exist

#### Scenario: Ось может не иметь дефолта

- **WHEN** an axis declaration carries no default value
- **THEN** the declaration MUST remain valid with an empty default
- **THEN** removing the style that was the default MUST leave the declaration in place

### Requirement: Declared axis values are stored, not derived

`ds-service` SHALL store every declared value of an axis, including values for which the appearance
carries no property override.

#### Scenario: Значение без переопределений сохраняется

- **WHEN** an appearance declares axis `shape` with values `default` and `pilled`
- **WHEN** only `pilled` carries property overrides
- **THEN** both values MUST be stored as declared values of that axis
- **THEN** reading the declaration back MUST yield both values

#### Scenario: Ось без единого использованного значения сохраняется

- **WHEN** an appearance declares an axis whose values carry no property overrides at all
- **THEN** the axis MUST be stored with its declared values
- **THEN** the axis MUST be present when the appearance is read back

#### Scenario: Порядок значений оси сохраняется

- **WHEN** declared values of an axis are stored
- **THEN** their order MUST be expressed by an explicit position
- **THEN** reading them back MUST yield the same order

### Requirement: Property value completeness

`ds-service` SHALL store every field a property value carries in a component configuration, so that
the value can be returned in the form it was received.

#### Scenario: Alpha сохраняется

- **WHEN** a property value carries `alpha`
- **THEN** the stored value MUST keep it
- **THEN** reading the value back MUST return the same `alpha`

#### Scenario: Adjustment сохраняется

- **WHEN** a property value of type `shape` carries `adjustment`
- **THEN** the stored value MUST keep it
- **THEN** reading the value back MUST return the same `adjustment`

#### Scenario: Значение состояния несёт свои поля

- **WHEN** a property value carries a state override with its own `alpha`
- **THEN** that `alpha` MUST be stored on the row that carries the state set
- **THEN** it MUST NOT be merged with the base value

#### Scenario: Состояние со своим типом разрешает свой токен

- **WHEN** a state override declares a type that differs from the type of the base value
- **THEN** the token reference of that override MUST be resolved by the type of the override
- **THEN** it MUST NOT be resolved by the type of the base value
- **THEN** an override whose type refers to a token MUST NOT lose the reference because the base
  value is of a type that carries no token

#### Scenario: Значение сохраняется в исходной записи

- **WHEN** `alpha` or `adjustment` is stored
- **THEN** it MUST be kept in the textual form in which it was received
- **THEN** it MUST NOT be normalized to a numeric representation

### Requirement: Property type describes the API slot

`ds-service` SHALL treat `properties.type` as the type of the component API slot, imported from
component code. A paint slot SHALL be stored as `color`, which denotes the family of values that
covers both a solid colour and a gradient. `gradient` SHALL NOT be stored as the type of a paint
slot: it discriminates a value, not a slot.

#### Scenario: Словарь типов слота — словарь типов API

- **WHEN** the set of types a property may be stored with is defined
- **THEN** it MUST be the vocabulary declared by component code
- **THEN** it MUST NOT contain `gradient`
- **THEN** the set of types a configuration value may declare MUST be defined separately, and MUST contain `gradient`

#### Scenario: Слот не зависит от дизайн-системы

- **WHEN** two design systems give the same component property values of different types
- **THEN** the type stored on the property MUST stay the same for both
- **THEN** the property row MUST remain one row shared by both design systems

#### Scenario: Импорт конфигурации не переписывает слот

- **WHEN** a component configuration is imported
- **THEN** the import MUST NOT write the type stored on the property
- **THEN** importing a configuration whose values are all gradients MUST leave a `color` slot as `color`

#### Scenario: Повторная заливка другой дизайн-системы не меняет слот

- **WHEN** a design system is imported after another design system that used the same property
- **THEN** the type stored on the property MUST be the one imported from component code
- **THEN** it MUST NOT depend on the order in which design systems were imported

### Requirement: Value type is derived per value

`ds-service` SHALL NOT store the type of a property value. The type SHALL be derived separately for
every stored value — an invariant value, a variation value, a cross-axis combination and a state
override alike — from the token that value refers to, falling back to the type of the property.

#### Scenario: Тип значения выводится из токена

- **WHEN** a property value refers to a token
- **WHEN** the token type is `gradient`
- **THEN** the value MUST be reported with type `gradient`
- **THEN** the type stored on the property MUST remain unchanged

#### Scenario: Одно свойство несёт оба типа в разных вариациях

- **WHEN** a property refers to a colour token under one axis value and to a gradient token under another
- **THEN** each value MUST be reported with the type derived from its own token
- **THEN** the two values MUST NOT be reduced to one type

#### Scenario: Переопределение состояния выводит свой тип

- **WHEN** the base value of a property refers to a colour token
- **WHEN** its state override refers to a gradient token
- **THEN** the override MUST be reported with type `gradient`
- **THEN** the base value MUST be reported with type `color`

#### Scenario: Кросс-осевое сочетание выводит свой тип

- **WHEN** a value stored as a cross-axis combination refers to a gradient token
- **THEN** the combination MUST keep a reference to that token
- **THEN** the value MUST be reported with type `gradient`
- **THEN** the type MUST NOT be derived from the token name held as text

#### Scenario: Значение без разрешённого токена берёт тип свойства

- **WHEN** a property value refers to a token name that does not exist in the design system
- **THEN** the value MUST be reported with the type stored on the property
- **THEN** the value itself MUST still be reported

#### Scenario: Невыведенный тип предъявляется, а не умалчивается

- **WHEN** an export reports values whose type could not be derived because their token reference
  is unresolved
- **THEN** the response MUST list those values
- **THEN** the response MUST NOT present the fallback type as a derived one
- **THEN** the export MUST NOT be rejected because of them

#### Scenario: Литеральное значение берёт тип свойства

- **WHEN** a property value carries a literal rather than a token reference
- **THEN** the value MUST be reported with the type stored on the property
- **THEN** it MUST NOT be listed as a value whose type could not be derived

#### Scenario: Один тип свойства покрывает цвет и градиент

- **WHEN** a property is declared with type `color` by component code
- **WHEN** its values refer to both colour and gradient tokens
- **THEN** the property type MUST remain `color`
- **THEN** the import MUST NOT report this as a type mismatch

#### Scenario: Paint-слот без единого сплошного цвета сообщается отдельно

- **WHEN** an imported package gives a property with a paint slot only gradient values, never a colour one
- **THEN** the import MUST report that property separately from type mismatches
- **THEN** the report MUST NOT reject the configuration
- **THEN** the report MUST be computed over the whole imported package, not over a single configuration
- **WHEN** one configuration of the package gives the property only gradients while another gives it a colour
- **THEN** the property MUST NOT appear in that report

#### Scenario: Имя токена однозначно определяет вид

- **WHEN** the type of a value is derived from its token
- **THEN** the derivation MUST rely on token identity within the design system
- **THEN** a token name MUST NOT be able to denote both a colour and a gradient in one design system

### Requirement: Component name belongs to the component code

`ds-service` SHALL treat the stored component name as the name used by component code, imported
from `uikit-compose-api-meta.json`. Appearance configurations SHALL NOT rewrite it.

#### Scenario: Имя пишет только импорт метаинформации кода

- **WHEN** the global layer of components is populated
- **THEN** the component name MUST be the name declared by `uikit-compose-api-meta.json`
- **THEN** seeds MUST use the same spelling as `uikit-compose-api-meta.json`
- **THEN** importing a component configuration MUST NOT create or rename a component

#### Scenario: Имя конфигурации выводится обратимо

- **WHEN** the component name is reported for a component package
- **THEN** it MUST be derived from the stored name by lowering camel-case boundaries to hyphens
- **THEN** the derivation MUST be verified by converting the result back and comparing it with the stored name

#### Scenario: Необратимое имя отклоняется

- **WHEN** converting the derived name back does not reproduce the stored name
- **THEN** the request MUST be rejected with a deterministic error naming the component
- **THEN** a name that cannot be derived MUST NOT be reported

### Requirement: Component configuration export

`ds-service` SHALL provide an endpoint that returns every component configuration of a design system
in one response, mirroring the import endpoint.

#### Scenario: Export адресует дизайн-систему путём запроса

- **WHEN** a client requests an export
- **THEN** дизайн-система MUST задаваться через `designSystemId` в пути; входное тело MUST NOT дублировать это поле
- **THEN** путь MUST содержать идентификатор дизайн-системы; имя системы MUST NOT использоваться вместо него
- **THEN** the response MUST contain every component configuration of that design system

#### Scenario: Export требует read scope

- **WHEN** the request carries project scopes
- **WHEN** the scopes do not include `components:read`
- **THEN** the endpoint MUST reject the request
- **THEN** the rejection MUST happen before the configurations are assembled

#### Scenario: Export отдаёт common формат именами

- **WHEN** the response carries a component configuration
- **THEN** axes MUST be identified by their name, not by a database identifier
- **THEN** `rootVariationId`, `colorSchemeVariationId`, `defaults[].id` and `targets[].properties[].id` MUST all use axis names

#### Scenario: Export детерминирован

- **WHEN** the same design system is exported twice without intervening changes
- **THEN** both responses MUST list components in the same order
- **THEN** both responses MUST list axes, axis values and properties in the same order

#### Scenario: Правило типа общее для всех читающих ручек

- **WHEN** any endpoint of `ds-service` returns a component configuration
- **THEN** it MUST report the type derived for each value
- **THEN** two endpoints MUST NOT report different types for the same stored value

#### Scenario: Export пишет фактический тип значения

- **WHEN** an export serialises a property value
- **THEN** the `type` field MUST carry the type derived for that value
- **THEN** it MUST NOT carry the type stored on the property when the two differ
- **THEN** a value of type `color` or `gradient` MUST be placed in `default`
- **THEN** a value of any other type MUST be placed in `value`

#### Scenario: Export пишет тип состояния только при расхождении

- **WHEN** an export serialises a state override whose derived type differs from the derived type of the base value
- **THEN** the override MUST carry its own type
- **WHEN** the two derived types are the same
- **THEN** the override MUST NOT carry a type

#### Scenario: Export отклоняет дизайн-систему без версии

- **WHEN** the design system has no published version
- **THEN** the endpoint MUST reject the request with a deterministic error
- **THEN** it MUST NOT substitute a placeholder version

### Requirement: Colour scheme axis role is stored, not derived

The service SHALL store which axis of an appearance plays the colour scheme role as a reference from the
appearance to one of its declared axes, because the role is declared by the configuration and cannot be
recovered from the axis name. Deriving it from the name `view` holds only for design systems that happen to
use that name. An appearance SHALL have at most one colour scheme axis, and that axis SHALL be declared at
the same appearance.

#### Scenario: Роль оси сохраняется при заливке

- **WHEN** an import receives a configuration carrying `colorSchemeVariationId`
- **THEN** the named axis MUST be stored as the colour scheme axis of that appearance
- **THEN** reading the appearance back MUST report the same axis as the colour scheme axis

#### Scenario: Выгрузка опирается на сохранённую роль

- **WHEN** an export assembles a component configuration
- **THEN** `colorSchemeVariationId` MUST name the axis stored as the colour scheme axis
- **THEN** the export MUST NOT identify the colour scheme axis by its name

#### Scenario: Ось схемы под любым именем возвращается блоком view

- **WHEN** an appearance stores a colour scheme axis named `state`
- **THEN** the exported configuration MUST place the values of that axis in `view`
- **THEN** it MUST NOT place them among the ordinary variations

#### Scenario: Appearance без оси схемы

- **WHEN** an appearance stores no colour scheme axis
- **THEN** the exported configuration MUST carry `colorSchemeVariationId` as absent
- **THEN** every axis MUST be exported as an ordinary variation

#### Scenario: Роль принадлежит оси этого appearance

- **WHEN** a colour scheme role is assigned to an axis
- **THEN** that axis MUST be declared at the same appearance
- **THEN** an axis declared only at another appearance MUST be rejected

#### Scenario: Назначение роли другой оси переносит её

- **WHEN** a colour scheme role is assigned to an axis while another axis of the appearance holds it
- **THEN** the previous axis MUST lose the role
- **THEN** the appearance MUST report exactly one colour scheme axis

#### Scenario: Удаление оси снимает роль

- **WHEN** the axis holding the colour scheme role is removed from the appearance
- **THEN** the appearance MUST report no colour scheme axis

### Requirement: View entry key is stored apart from the axis value

`ds-service` SHALL treat the key of a `view` entry as an authored label of that entry and the value named
by the entry's own `binding` as the axis value. The two coincide in some design systems and differ in
others, so the key MUST NOT be used to identify the axis value.

#### Scenario: Значение оси берётся из binding записи

- **WHEN** an import receives a `view` entry with key `state-accent` whose binding says `{name: state, value: accent}`
- **THEN** the entry MUST be attached to the axis value `accent`
- **THEN** no axis value named `state-accent` MUST be created

#### Scenario: Ключ записи сохраняется как подпись

- **WHEN** a `view` entry carries a key that differs from its axis value
- **THEN** the key MUST be stored as the authored identifier of that axis value
- **THEN** an export MUST reproduce the entry under the stored key

#### Scenario: Ключ отсутствует у значения, не пришедшего из конфигурации

- **WHEN** an axis value carries no stored authored identifier
- **THEN** an export MUST use the axis value name as the `view` entry key

#### Scenario: Запись view без binding

- **WHEN** a `view` entry carries no `binding`
- **THEN** the entry MUST be attached to the axis value named by its key
- **THEN** the import MUST NOT invent an axis value that the declaration does not carry

### Requirement: Variation parent is derived, not stored

`ds-service` SHALL NOT store the parent of an axis value. The parent is recoverable from the stored
authored identifiers, and storing it duplicates a fact the model already holds.

#### Scenario: Родитель не хранится

- **WHEN** an import records an axis value carrying an authored identifier
- **THEN** it MUST NOT store a separate parent for that value

#### Scenario: Выгрузка не отдаёт родителя

- **WHEN** an export serialises an axis value
- **THEN** the value MUST carry its authored identifier when one is stored
- **THEN** the value MUST NOT carry a parent

### Requirement: Stored identifiers are named by their origin

The model SHALL name the stored variation identifier after its origin rather than after a platform
or a serialisation format. The stored fact is an identifier written by the author of the
configuration that the model cannot compute.

#### Scenario: Модель не несёт признака платформы

- **WHEN** an axis value stores the identifier written in the source configuration
- **THEN** the field MUST be named `authored_id` in persistence and `authoredId` in the common format
- **THEN** neither name MUST refer to a platform or to a serialisation format

### Requirement: Import reports identifiers it cannot derive

`ds-service` SHALL report configurations whose variation identifiers do not follow from the values of
their axes, so that the need to store them stays measurable instead of silent.

#### Scenario: Невыводимый идентификатор попадает в отчёт

- **WHEN** an import receives a variation whose identifier differs from the identifier that its axis values would produce
- **THEN** the import report MUST name that configuration
- **THEN** the import MUST NOT reject the configuration

#### Scenario: Выводимый идентификатор молчит

- **WHEN** every variation identifier of a configuration follows from its axis values
- **THEN** the import report MUST NOT mention that configuration

### Requirement: Declared axis type is stored beside the role

`ds-service` SHALL store the axis type declared by the configuration separately from the colour
scheme role, because the two are independent: the role says where the values of the axis go, the
declared type says how the axis is announced in `bindings`.

#### Scenario: Тип объявления сохраняется

- **WHEN** an import receives an axis whose configuration declares a type
- **THEN** that type MUST be stored on the axis declaration
- **THEN** an export MUST return it unchanged

#### Scenario: Ось схемы, объявленная перечислением

- **WHEN** an axis carries the colour scheme role and is declared `enum`
- **THEN** both facts MUST be stored
- **THEN** an export MUST report the role and the declared type separately

#### Scenario: Тип не объявлен

- **WHEN** a configuration declares no type for an axis
- **THEN** the stored declared type MUST be absent
- **THEN** the type MUST be derived when the configuration is assembled back

### Requirement: Flag variation is a single style named true

`ds-service` SHALL хранить вариацию-флаг (`pilled`, `stretch`) как вариацию с единственным стилем `true`
без дефолта, как в конфиге ядра. Стиль `false` SHALL NOT существовать: выключенное состояние — отсутствие
дефолта и отсутствие ключа в `defaults` конфига.

#### Scenario: Флаг без дефолта

- **WHEN** сид или импорт заводит вариацию с единственным стилем `true`
- **THEN** объявление вариации на appearance MUST остаться без дефолта
- **THEN** экспорт конфига MUST NOT содержать ключ этой вариации в `defaults`

#### Scenario: Стиль false не заводится

- **WHEN** конфиг оформления описывает только включённое состояние флага
- **THEN** сид MUST NOT создавать стиль `false`
- **THEN** проп компонента в пакете MUST типизироваться как `boolean`

#### Scenario: Дефолт снимается

- **WHEN** у объявления вариации снимают дефолт
- **THEN** объявление MUST остаться на месте с пустым дефолтом

### Requirement: Web parameter name equals the core token key

Имя web-параметра свойства SHALL совпадать с ключом объекта токенов ядра компонента (`buttonHeight`,
`itemColorHover`). Имя CSS-переменной SHALL NOT храниться в модели: его выводят потребители по ключу.

#### Scenario: Параметр хранится ключом

- **WHEN** свойство получает web-параметр
- **THEN** его имя MUST быть ключом объекта токенов ядра
- **THEN** оно MUST NOT начинаться с `--plasma`

#### Scenario: Ключ состояния выводится

- **WHEN** значение свойства задано для состояния
- **THEN** ключ состояния MUST выводиться из базового ключа суффиксом (`Hover`, `Active`)
- **THEN** отдельный web-параметр для состояния MUST NOT храниться

### Requirement: Value property carries a raw CSS string

Свойство типа `value` SHALL нести строку CSS без ссылки на токен и без преобразований, и SHALL
отдаваться всем потребителям как есть.

#### Scenario: Значение без токена

- **WHEN** свойство `value` получает `100%` или `var(--plasma-x)`
- **THEN** строка MUST быть сохранена без изменений
- **THEN** ссылка на токен темы MUST отсутствовать

#### Scenario: Все ручки отдают строку как есть

- **WHEN** любой читающий endpoint возвращает значение свойства `value`
- **THEN** он MUST вернуть сохранённую строку без нормализации

### Requirement: Style combinations are seedable

Значения на сочетании стилей разных вариаций SHALL записываться сидом в `style_combinations` по
именам стилей и вариаций.

#### Scenario: Сочетание по именам

- **WHEN** сид appearance содержит `combinations` с `styles: { view: 'clear', itemView: 'accent' }`
- **THEN** сидер MUST разрешить имена в стили и записать значение на сочетание
- **THEN** повторный сид MUST NOT дублировать сочетание

### Requirement: Root axis role is stored

The service SHALL store which axis of an appearance is the root axis as a reference from the appearance to
one of its declared axes. An appearance SHALL have at most one root axis, and that axis SHALL be declared at
the same appearance. The export MUST NOT identify the root axis by its name.

#### Scenario: Корень сохраняется при заливке

- **WHEN** an import receives a configuration carrying `rootVariationId`
- **THEN** the named axis MUST be stored as the root axis of that appearance
- **THEN** reading the appearance back MUST report the same axis as the root axis

#### Scenario: Корень под любым именем возвращается выгрузкой

- **WHEN** an appearance stores a root axis named `shape` and also declares an axis named `size`
- **THEN** the exported configuration MUST carry `rootVariationId` naming `shape`

#### Scenario: Указанный корень отсутствует среди осей

- **WHEN** an import receives a `rootVariationId` that names no axis of the configuration
- **THEN** the import MUST be rejected
- **THEN** the import MUST NOT substitute another axis as the root

#### Scenario: Роль принадлежит оси этого appearance

- **WHEN** the root role is assigned to an axis
- **THEN** that axis MUST be declared at the same appearance
- **THEN** an axis declared only at another appearance MUST be rejected

#### Scenario: Назначение корня другой оси переносит роль

- **WHEN** the root role is assigned to an axis while another axis of the appearance holds it
- **THEN** the previous axis MUST lose the role
- **THEN** the appearance MUST report exactly one root axis

#### Scenario: Одна ось не бывает корнем и осью схемы через ручки осей

- **WHEN** a request assigns the root role to the colour scheme axis, or the colour scheme role to the root axis
- **THEN** the request MUST be rejected as a conflict
- **THEN** the stored roles MUST remain unchanged

### Requirement: Absent root falls back to a derived axis

The service SHALL choose the root axis by a fixed fallback order and store it, when a configuration does not
carry `rootVariationId` or the root role is released by removing its axis. The candidates are the axes other
than the colour scheme axis; the order is: the axis named `size`; otherwise the first candidate by position;
otherwise none.

#### Scenario: Корня нет в конфиге, есть ось size

- **WHEN** an import receives a configuration without `rootVariationId` that declares an axis named `size`
- **THEN** that axis MUST be stored as the root axis

#### Scenario: Корня нет в конфиге и нет оси size

- **WHEN** an import receives a configuration without `rootVariationId` that declares axes `shape` and `view`, with `view` as the colour scheme axis
- **THEN** `shape` MUST be stored as the root axis

#### Scenario: Ось схемы не становится корнем по фолбэку

- **WHEN** the only declared axis is the colour scheme axis and the configuration carries no `rootVariationId`
- **THEN** the appearance MUST store no root axis

#### Scenario: Первая ось, созданная ручкой осей, становится корнем

- **WHEN** an axis is created through the axis endpoint for an appearance that has no root axis
- **THEN** the axis MUST become the root unless it is the colour scheme axis

#### Scenario: Снятая с оси роль корня не возвращается ей по фолбэку

- **WHEN** the root role is released from an axis by a request and other candidate axes exist
- **THEN** the root MUST be chosen again by the fallback order among the other axes
- **THEN** the released axis MUST NOT be chosen again

#### Scenario: Appearance без осей

- **WHEN** an appearance declares no axes
- **THEN** the exported configuration MUST carry `rootVariationId` as absent

#### Scenario: Удаление корневой оси пересчитывает корень

- **WHEN** the root axis is removed from an appearance that declares other axes
- **THEN** the root MUST be chosen again by the fallback order
- **THEN** the removed axis MUST NOT remain referenced

### Requirement: Axis roles are available through axis endpoints

The endpoints that create, update and return appearance axes SHALL carry both roles. `isColorScheme` and
`isRoot` of an axis SHALL be true exactly for the axis the appearance references for that role, and SHALL NOT
be stored independently of that reference.

#### Scenario: Ответ несёт обе роли

- **WHEN** an endpoint returns an appearance axis
- **THEN** the response MUST contain `isColorScheme` and `isRoot`
- **THEN** each MUST agree with the references stored on the appearance

#### Scenario: Запрос на создание оси назначает роль

- **WHEN** a request creates an axis with `isRoot` set to true
- **THEN** the appearance MUST reference that axis as its root

#### Scenario: Снятие роли с оси без роли

- **WHEN** a request sets `isRoot` to false on an axis that is not the root
- **THEN** the stored roles MUST remain unchanged

#### Scenario: Снятие роли цветовой схемы

- **WHEN** a request sets `isColorScheme` to false on the colour scheme axis
- **THEN** the appearance MUST report no colour scheme axis

### Requirement: Stored roles are migrated from the previous model

Existing appearances SHALL receive the new references from the data already stored: the colour scheme axis
from the axis flagged as colour scheme, and the root axis by the fallback order. The previous colour scheme
flag SHALL remain equal to the new reference while the column exists.

#### Scenario: Роль схемы переносится из флага

- **WHEN** the migration runs on an appearance with a flagged colour scheme axis
- **THEN** the appearance MUST reference that axis as its colour scheme axis

#### Scenario: Корень проставляется существующим appearance

- **WHEN** the migration runs on an appearance with axes and no stored root
- **THEN** the root MUST be set by the fallback order, after the colour scheme axis is transferred

#### Scenario: Флаг остаётся синхронным

- **WHEN** the colour scheme role changes through any endpoint
- **THEN** the previous colour scheme flag MUST be updated in the same transaction
- **THEN** the flag MUST be true only on the axis the appearance references

### Requirement: Действующее имя оси и значения принадлежит оформлению

`ds-service` SHALL хранить необязательное отображаемое имя оси и значения оси в объявлении оформления. Действующим именем SHALL считаться отображаемое имя, а при его отсутствии — `variations.name` либо `styles.name`.

#### Scenario: Два оформления называют ось по-разному

- **WHEN** одна ось компонента объявлена в двух оформлениях с разными отображаемыми именами
- **THEN** каждое оформление MUST сохранить своё имя
- **THEN** запись имени одного оформления MUST NOT менять имя другого

#### Scenario: Имя не задано

- **WHEN** отображаемое имя не задано
- **THEN** действующим именем MUST быть `variations.name` либо `styles.name`

#### Scenario: Конфигурация использует действующие имена

- **WHEN** строится конфигурация оформления для экспорта, превью или чтения
- **THEN** оси и значения MUST называться действующими именами
- **THEN** `authoredId` значений MUST остаться без изменений

#### Scenario: Импорт задаёт действующие имена

- **WHEN** импортируется конфигурация оформления
- **THEN** оси и значения MUST сопоставляться по действующим именам оформления
- **THEN** новые оси и значения MUST получать имена конфигурации

### Requirement: Отображаемое имя — изменяемое поле объявления

Отображаемое имя оси и значения оси SHALL быть изменяемым полем объявления оформления в модели редакций change `add-versioned-multi-user-editing` (`appearance_variation_revisions`, `appearance_variation_value_revisions`) и SHALL участвовать в журнале изменений и откате как обычное поле.

#### Scenario: Переименование попадает в журнал

- **WHEN** ось или значение оси переименовано в активном черновике
- **THEN** журнал MUST содержать изменение поля отображаемого имени этой сущности
- **THEN** откат изменения MUST вернуть прежнее имя

#### Scenario: Чтение опубликованной версии

- **WHEN** конфигурация читается с `versionId` опубликованной версии
- **THEN** действующие имена MUST соответствовать границе этой версии

#### Scenario: Импорт сохраняет имена

- **WHEN** импорт заменяет оформление
- **THEN** отображаемые имена осей и значений, оставшихся в конфигурации, MUST сохраниться

### Requirement: Признак конфигурации по умолчанию

`ds-service` SHALL хранить у оформления признак `isDefault` как изменяемое поле модели редакций (`appearance_revisions`). Для пары (дизайн-система, компонент) на любой границе версии ровно одно действующее оформление MUST иметь `isDefault = true`.

#### Scenario: Чтение опубликованной версии

- **WHEN** оформления читаются с `versionId` опубликованной версии
- **THEN** `isDefault` MUST соответствовать границе этой версии

#### Scenario: Признак в журнале

- **WHEN** оформление создано в черновике
- **THEN** журнал MUST содержать запись `CREATE` с признаком

### Requirement: Объявление оси ссылается на ось своей системы

Объявление оси в оформлении SHALL ссылаться на ось вариации той же дизайн-системы и того же компонента, что и само оформление.

#### Scenario: Ось другой системы

- **WHEN** запись объявляет в оформлении системы A ось системы B
- **THEN** `ds-service` MUST отклонить запись
- **THEN** объявления остальных осей оформления MUST NOT измениться

### Requirement: Свойство enum хранит список допустимых значений

`ds-service` SHALL хранить у свойства типа `enum` упорядоченный список допустимых значений и
значение по умолчанию; у свойств других типов списка SHALL NOT быть. DTO свойства — ответы ручек
модели свойств и `ComponentPropertyDto` редактора — SHALL отдавать список в поле `values`, значение
по умолчанию — в поле `defaultValue`.

#### Scenario: Список у enum

- **WHEN** клиент читает свойства `TextField`
- **THEN** свойство `labelPlacement` MUST иметь `type: 'enum'`, `values: ['none', 'outer', 'inner']` и `defaultValue: 'outer'`

#### Scenario: Создание и изменение свойства

- **WHEN** запрос `POST` или `PATCH` к ручке свойств создаёт `enum` без `values`, передаёт `values` для другого типа, задаёт `defaultValue` вне списка или меняет тип свойства со значениями с `enum` или на `enum`
- **THEN** ручка MUST ответить 400 с ошибкой валидации и MUST NOT записать изменения

#### Scenario: Свойство уже в релизе Core

- **WHEN** `PATCH` меняет тип или `values` свойства любого типа, входящего в снимок хотя бы одного релиза Core, включая технический снимок `migration-snapshot`
- **THEN** ручка MUST ответить 409 `CORE_RELEASE_PROPERTY_IMMUTABLE` до проверок на 400 и MUST NOT записать изменения

#### Scenario: Тип в контракте API

- **WHEN** проверяется `openapi/documentation.yaml`
- **THEN** перечисления типа свойства и типа значения MUST содержать `enum`
- **THEN** ручки свойств MUST описывать `values` и `defaultValue`

### Requirement: Значение enum проверяется при любой записи

`ds-service` SHALL принимать значение свойства `enum` на инварианте, значении вариации и пересечении
вариаций только литералом из списка допустимых значений — без ссылки на токен, `alpha`, поправки и
состояний — во всех путях записи: операциях редактора, старых сценариях создания значений и
пересечений, импорте native-конфигурации, дублировании конфигурации и сидах. Проверка SHALL быть
доменной и SHALL NOT зависеть от признака поддержки состояний.

#### Scenario: Допустимое значение на пересечении

- **WHEN** клиент записывает `labelPlacement: none` на пересечение `size: xs` + `labelPlacement: outer`
- **THEN** значение MUST быть сохранено и отдано экспортом с типом `enum`

#### Scenario: Недопустимое значение

- **WHEN** клиент записывает `labelPlacement: left`
- **THEN** запрос MUST быть отклонён с кодом `invalid_enum_value` и списком допустимых значений
- **THEN** конфигурация и журнал изменений MUST остаться без изменений

#### Scenario: Недопустимое значение в импорте конфигурации

- **WHEN** `dsbuilder components push` передаёт конфигурацию с `labelPlacement: left` или с состоянием у `labelPlacement`
- **THEN** импорт MUST отклонить конфигурацию с ошибкой, называющей компонент, свойство и значение

#### Scenario: Токен, alpha, поправка и состояние у enum

- **WHEN** любой путь записи передаёт для свойства `enum` ссылку на токен, `alpha`, поправку или состояние
- **THEN** запись MUST быть отклонена с ошибкой валидации

#### Scenario: Платформенная поправка у enum

- **WHEN** ручка создания или изменения платформенной поправки инварианта или значения вариации получает поправку к
  значению свойства `enum`
- **THEN** запрос MUST быть отклонён той же ошибкой `invalid_enum_value`, что и запись поправки в самом значении
- **THEN** поправка MUST NOT быть сохранена

#### Scenario: Дублирование оформления с платформенной поправкой у enum

- **WHEN** у допустимого литерала `enum` в исходном оформлении осталась платформенная поправка, сохранённая до смены
  типа свойства
- **THEN** дублирование MUST быть отклонено, как для собственной поправки значения, и копия MUST NOT быть создана

#### Scenario: Запись литерала снимает платформенные поправки

- **WHEN** литерал `enum` (в том числе тот же самый) записывается в значение инварианта или вариации, у которого
  остались платформенные поправки от прежнего типа свойства, — операцией оформления (`PUT
  /appearances/{id}/property-values`) или правкой строки значения (`PATCH /invariant-property-values/{id}`,
  `PATCH /variation-property-values/{id}`), которой сохраняет инспектор
- **THEN** запись MUST удалить эти поправки вместе с записью литерала, как их удаляет очистка значения
- **THEN** проблема `CORE_ENUM_VALUE_UNAVAILABLE` по этому значению и отказ дублирования MUST исчезнуть

### Requirement: Сиды задают поведение TextField на xs

Данные дизайн-системы `base` SHALL содержать в обоих оформлениях `TextField` (`default`, `clear`)
пересечение `size: xs` + `labelPlacement: inner` со значением свойства `enum` `labelPlacement:
none`. Правило SHALL храниться в файле дополнений сидов `js/cli` и SHALL накладываться
`seeds:update`.

#### Scenario: Новая дизайн-система сохраняет прежнее поведение

- **WHEN** создаётся дизайн-система из `base`
- **THEN** обе конфигурации `TextField` MUST содержать это пересечение
- **THEN** сгенерированный `TextField` при `size="xs" labelPlacement="inner"` MUST NOT показывать подпись

#### Scenario: Перегенерация сидов

- **WHEN** выполняется `npm run seeds:update`
- **THEN** `component-seeds.json` MUST содержать пересечение из файла дополнений

### Requirement: Инициализация компонентов не зависит от отсутствующего свойства

Инициализация компонентов новой дизайн-системы и запись шаблонов в существующий черновик SHALL пропускать значение и связь вариации со свойством, которого нет, с предупреждением в журнале с именем компонента и свойства, и SHALL записывать остальные значения и компоненты.

#### Scenario: Система инициализирует компоненты из шаблонов

- **WHEN** система инициализирует компоненты из шаблонов
- **THEN** Инициализация компонентов новой дизайн-системы и запись шаблонов в существующий черновик SHALL
пропускать значение и связь вариации со свойством, которого нет, с предупреждением в журнале с именем
компонента и свойства, и SHALL записывать остальные значения и компоненты. Инициализация новой
дизайн-системы выполняется до выбора Core и SHALL проверять наличие свойства и значения `enum` по
общему каталогу; запись шаблонов в черновик SHALL проверять их по Core, выбранному черновиком.
Компонент, у которого пропущены все значения из сидов, SHALL NOT создаваться; компоненты без значений в
сидах SHALL создаваться как раньше.

#### Scenario: Сиды выкачены раньше импорта меты

- **WHEN** сиды содержат значение `labelPlacement` типа `enum`, а общий каталог стенда этого свойства ещё не содержит
- **THEN** новая дизайн-система MUST получить все компоненты и значения, кроме этого
- **THEN** журнал MUST содержать предупреждение с `TextField` и `labelPlacement`

#### Scenario: Ссылки пропускаемого значения не проверяются

- **WHEN** в выбранном Core нет свойства шаблона, а токен, на который ссылается только его значение, удалён из черновика
- **THEN** запись шаблона MUST пропустить это значение и записать остальные, без ошибки о недостающем токене

