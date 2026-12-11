## ADDED Requirements

### Requirement: Кодек переносит значение enum

Кодек SHALL записывать значение свойства `enum` в поле `value` native-формата с `type: 'enum'` и
SHALL переносить его в обе стороны без изменений, включая значения на пересечениях вариаций. Тип
свойства `enum` SHALL NOT смешиваться с видом вариации `bindings[].type: 'enum'`.

#### Scenario: enum на пересечении

- **WHEN** конфигурация содержит `labelPlacement: none` на пересечении `size: xs` + `labelPlacement: outer`
- **THEN** native-конфигурация MUST содержать запись `variations` с `binding` из двух членов и `props.labelPlacement = { type: 'enum', value: 'none' }`
- **THEN** обратное преобразование MUST вернуть то же значение на то же пересечение

#### Scenario: enum без default

- **WHEN** кодек пишет значение `enum`
- **THEN** поле `default` MUST NOT заполняться

#### Scenario: Вариация и свойство с одним именем

- **WHEN** у компонента есть вариация `labelPlacement` вида `enum` и свойство `labelPlacement` типа `enum`
- **THEN** кодек MUST сохранить вариацию в `bindings`, а значение свойства — в `props`, без взаимной подмены
