## MODIFIED Requirements

### Requirement: Component CodeBinding
Service MUST создавать одну `component-style` binding на каждый component с subject `components.<key>` и сохранять props, `styleApi` и variations в platform payload.

#### Scenario: Compose component преобразован
- **WHEN** Compose component содержит key, style API и variations с `composeReference`
- **THEN** service SHALL создать одну binding компонента
- **AND** все variation references SHALL находиться в payload этой binding

#### Scenario: Variation не является отдельной binding
- **WHEN** component содержит несколько variations
- **THEN** service MUST NOT создавать отдельный `codeBindingId` для каждой variation

#### Scenario: Базовая вариация без имени
- **WHEN** variation компонента в `components-info` имеет пустой `name`, например базовый стиль SwiftUI с `reference`, совпадающим с именем компонента
- **THEN** service MUST принять artifact и сохранить эту variation в payload binding
- **AND** service MUST NOT создавать lookup term по пустому имени
- **AND** lookup terms по `reference` этой variation SHALL создаваться как для остальных variations
