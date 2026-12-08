## ADDED Requirements

### Requirement: Рантайм-пропсы ядра объявляются словарём runtimeProps

`generate-api-meta` SHALL читать экспорт `runtimeProps` файла токенов компонента наряду со словарём
токенов. Каждый ключ SHALL давать параметр с `type: 'enum'`, `paramName`, равным имени пропа ядра,
списком `values` из `@styleValues` и значением `default` из `@styleDefault`. Валидатор аннотаций
plasma SHALL принимать те же теги и словарь.

#### Scenario: Аннотированный рантайм-проп

- **WHEN** `TextField.tokens.ts` экспортирует `runtimeProps` с ключом `labelPlacement` и аннотацией `@styleType enum @styleValues none outer inner @styleDefault outer`
- **THEN** мета `TextField` MUST содержать параметр `{ paramName: 'labelPlacement', id: 'labelPlacement', type: 'enum', values: ['none', 'outer', 'inner'], default: 'outer' }`
- **THEN** сборка пакета plasma MUST проходить проверку аннотаций

#### Scenario: Ошибки аннотации рантайм-пропа

- **WHEN** у ключа `runtimeProps` нет `@styleValues`, список пуст или `@styleDefault` не входит в список
- **THEN** сборка меты MUST завершиться ошибкой с именем компонента и ключа

#### Scenario: Ключ runtimeProps с чужим именем свойства

- **WHEN** ключ `runtimeProps` аннотирован `@styleProp`, отличным от самого ключа, или его `id` совпадает с `id` CSS-токена компонента
- **THEN** сборка меты MUST завершиться ошибкой с именем компонента и ключа

#### Scenario: enum только в runtimeProps

- **WHEN** токен словаря CSS-переменных аннотирован `@styleType enum`, `@styleValues` или `@styleDefault`
- **THEN** сборка меты MUST завершиться ошибкой
