## ADDED Requirements

### Requirement: Описание компонента перечисляет связанные компоненты

Описание компонента `sdds.preview.description` SHALL содержать необязательное поле `relatedComponents` — список
имён компонентов, стили которых нужны story компонента в `payload.styles`. Список SHALL объединять компоненты,
которые рисуют все story компонента, и родителей и детей по `compose` из `web-adapter.json` пакета генератора.
Список SHALL NOT содержать сам описываемый компонент и повторы. Поле SHALL оставаться в протоколе версии 1:
хост, который его не знает, MUST иметь возможность его игнорировать.

#### Scenario: Компонент рисует вложенный компонент

- **WHEN** хост запросил `describe` для `AvatarGroup`, story которого рисуют `Avatar`
- **THEN** описание MUST содержать `relatedComponents: ["Avatar"]`

#### Scenario: Дочерние элементы по compose

- **WHEN** хост запросил `describe` для `Tabs`
- **THEN** `relatedComponents` MUST содержать `IconTabItem` и `TabItem`

#### Scenario: Родитель по compose

- **WHEN** хост запросил `describe` для `TabItem`
- **THEN** `relatedComponents` MUST содержать `Tabs`

#### Scenario: Компонент без связанных

- **WHEN** хост запросил `describe` для `Button`
- **THEN** описание MUST NOT содержать `relatedComponents` или MUST содержать пустой список

### Requirement: Плагин сообщает об отсутствии связанного компонента

Если story выбранного компонента рисует связанный компонент, а в `payload.styles` нет его стилей вариаций и
инвариантов, плагин SHALL ответить `sdds.preview.result` с `failure` и кодом `related_component_missing`,
назвав отсутствующий компонент в `message`. Плагин SHALL NOT передавать в story `undefined` вместо компонента.

#### Scenario: В payload нет стилей Avatar

- **WHEN** плагин получает payload `AvatarGroup`, в `styles` которого нет записей `Avatar` с `variation` и `name` или `invariant`
- **THEN** плагин MUST ответить `failure` с кодом `related_component_missing` и именем `Avatar` в `message`
- **AND** MUST NOT отрисовывать story
