## ADDED Requirements

### Requirement: Имя конфигурации компонента в payload
Объект `component` payload SHALL допускать необязательное поле `configuration` — имя конфигурации компонента, значения которой переданы в `properties` (`default`, `clear`). Поле описывается канонической схемой v1 без повышения номера версии. Клиент SHALL передавать имя выбранной в редакторе конфигурации в payload `WEB`; payload `COMPOSE` поле не получает, пока оно не нужно Compose-плагину. Плагин, которому имя не нужно, MUST игнорировать поле; payload без поля MUST оставаться корректным.

#### Scenario: Payload конфигурации clear
- **WHEN** в редакторе Range выбрана конфигурация `clear` и превью рисует web-плагин
- **THEN** payload MUST содержать `component.configuration: "clear"` и проходить схему v1

#### Scenario: Payload без конфигурации
- **WHEN** хост отправляет payload без `component.configuration`
- **THEN** payload MUST проходить схему v1, а плагины MUST отрисовать компонент как раньше
