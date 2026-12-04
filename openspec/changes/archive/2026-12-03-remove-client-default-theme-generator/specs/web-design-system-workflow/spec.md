## ADDED Requirements

### Requirement: Создание дизайн-системы не передаёт значений темы

Запрос веб-клиента `POST /api/projects/{projectId}/design-systems` SHALL содержать только поля, которые передаёт `designSystemsApi.create`: `name`, `projectName`, необязательное `description` и `projectId`. Запрос MUST NOT содержать значений, метаданных или вариаций токенов темы: значения токенов клиент не вычисляет, они появляются при создании темы.

#### Scenario: Создание и импорт без значений темы в запросе дизайн-системы

- **WHEN** пользователь создаёт дизайн-систему в клиенте или импортирует её из файла темы
- **THEN** тело запроса `POST /api/projects/{projectId}/design-systems` MUST содержать только `name`, `projectName`, `projectId` и при наличии `description`
- **AND** в нём MUST NOT быть значений, метаданных или вариаций токенов темы.
