## ADDED Requirements

### Requirement: Web-плагин выбирает шаблоны по конфигурации payload
Web-плагин SHALL разбирать необязательное поле `component.configuration` payload и выбирать шаблоны многозначных свойств компонента функцией выбора шаблонов конфигурации модуля `web-mapping`, по тому же правилу, что генератор пакета. Для связанных компонентов из `styles` и для payload без поля выбор SHALL выполняться без имени конфигурации (начиная с `default`, для компонентов без `default` — первая запись с шаблоном). Собственного правила выбора записи `styles` плагин MUST NOT содержать.

#### Scenario: Превью конфигурации clear
- **WHEN** payload Range содержит `component.configuration: "clear"`, а в адаптере у пары `indicatorWithoutLabelInner` шаблон `clear` — `$1 -1.25rem auto auto`
- **THEN** плагин MUST задать CSS-переменную ядра по шаблону `clear`

#### Scenario: Payload без конфигурации
- **WHEN** payload Range не содержит `component.configuration`
- **THEN** плагин MUST взять шаблоны `default`

#### Scenario: Связанный TabItem в story Tabs
- **WHEN** payload Tabs содержит в `styles` стили TabItem, у которого в адаптере записи `horizontal` и `vertical` без `default`
- **THEN** плагин MUST применить к TabItem шаблоны первой записи с шаблоном пары, как до этого изменения

### Requirement: Skeleton и связанный компонент Table
Story Skeleton плагина SHALL собирать компоненты как sdds-serv: `LineSkeleton` из `lineSkeletonConfig`, `TextSkeleton` — `textSkeleton(LineSkeleton)`, `RectSkeleton` из ядра; все три story SHALL получать значения компонента `Skeleton` дизайн-системы. Story Table SHALL брать линию загрузки из связанного компонента `Skeleton` дизайн-системы и SHALL NOT перечислять `LineSkeleton` среди связанных компонентов.

#### Scenario: Превью Table в дизайн-системе со Skeleton
- **WHEN** в дизайн-системе есть компонент `Skeleton` и нет `LineSkeleton`
- **THEN** превью Table MUST открываться без сообщения «Превью недоступно», а строка загрузки MUST иметь значения `Skeleton` дизайн-системы
