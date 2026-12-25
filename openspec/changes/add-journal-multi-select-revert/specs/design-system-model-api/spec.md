## MODIFIED Requirements

### Requirement: Полный разрешённый набор предметных маршрутов

`ds-service` SHALL обслуживать следующий канонический набор предметных маршрутов.

#### Scenario: Условия выполнения — Полный разрешённый набор предметных маршрутов

- **WHEN** сервис публикует предметные маршруты дизайн-системы
- **THEN** `P = /api/projects/{projectId}`, `D = P/design-systems/{designSystemId}`, `G = P/design-systems/catalog`.
- **AND** Совпадающие после переноса строки SHALL объединяться в один обработчик.
- **AND** Системное обогащение свойств/зависимостей SHALL иметь отдельный путь D; базовые глобальные чтения сохраняются на G.
- **AND** Ранее удалённые методы SHALL NOT восстанавливаться из старого манифеста.
- **AND** Административный импорт API-метаданных и маршруты сборок плагинов сохраняют существующую отдельную регистрацию и разрешения.

#### Scenario: Полный перечень маршрутов по ресурсам

- **WHEN** проверяется соответствие предметного API разрешённому набору маршрутов
- **THEN** набор MUST соответствовать следующей канонической таблице

| Методы | Канонический публичный путь |
|---|---|
| GET, POST | P/design-systems |
| GET, PATCH, DELETE | D |
| GET | D/components |
| GET | D/token-groups |
| GET | D/tokens |
| GET | D/components/{componentId}/styles |
| GET | D/components/{componentId}/editor-bundle |
| GET | D/tenants |
| GET | D/appearances |
| GET | D/changes/summary |
| GET | D/changes/token-ids |
| GET | D/changes |
| GET | D/changes/actions |
| GET | D/changes/actions/{actionId} |
| POST | D/changes/actions/{actionId}/revert |
| POST | D/changes/revert-draft |
| POST | D/changes/revert-selection/preview |
| POST | D/changes/revert-selection |
| GET, POST | D/versions |
| GET | D/versions/{id} |
| GET | D/versions (объединить список) |
| GET, POST | D/tenants |
| GET, PATCH, DELETE | D/tenants/{id} |
| GET, PUT | D/tenants/{id}/token-values |
| GET | D/tenants/{tenantId}/palette |
| GET | D/tenants/{tenantId}/palette/links |
| POST | D/tenants/{tenantId}/palette/groups |
| PATCH, DELETE | D/tenants/{tenantId}/palette/groups/{groupId} |
| PUT | D/tenants/{tenantId}/palette/token-groups/{tokenId} |
| POST | D/tenants/{tenantId}/palette/groups/{groupId}/ramps |
| DELETE | D/tenants/{tenantId}/palette/groups/{groupId}/ramps/{type}/{shade} |
| PUT | D/tenants/{tenantId}/palette/groups/{groupId}/ramps/{type}/{shade}/source |
| POST | D/tenants/{tenantId}/palette/groups/{groupId}/ramps/{type}/{shade}/rebuild |
| PATCH | D/tenants/{tenantId}/palette/groups/{groupId}/ramps/{type}/{shade}/steps/{step} |
| GET | D/color-token-usages |
| POST | D/tenants/{tenantId}/color-tokens |
| PUT | D/tenants/{tenantId}/color-tokens/{tokenId}/values |
| DELETE | D/tenants/{tenantId}/color-tokens/{tokenId} |
| POST | D/tenants/{tenantId}/color-tokens/{tokenId}/move |
| POST | D/tenants/{tenantId}/token-groups |
| PATCH, DELETE | D/tenants/{tenantId}/token-groups/{groupId} |
| GET, POST | D/tenants/{tenantId}/typography-styles |
| PATCH, DELETE | D/tenants/{tenantId}/typography-styles/{tokenId} |
| PATCH | D/tenants/{tenantId}/typography-styles/{tokenId}/name |
| PATCH, DELETE | D/tenants/{tenantId}/typography-groups/{group} |
| GET, POST | D/tenants/{tenantId}/size-tokens |
| PUT | D/tenants/{tenantId}/size-tokens/{tokenId}/value |
| DELETE, PATCH | D/tenants/{tenantId}/size-tokens/{tokenId} |
| GET, POST | D/tokens |
| GET, PATCH, DELETE | D/tokens/{id} |
| GET | D/tokens/{id}/values |
| GET, POST | D/token-values |
| GET, PATCH, DELETE | D/token-values/{id} |
| GET, POST | G/palette |
| GET, PATCH, DELETE | G/palette/{id} |
| GET | G/palette/by-type/{type} |
| GET | G/compose-preview/plugin |
| GET | G/web-preview/plugin |
| GET, POST | G/components |
| GET, PATCH | G/components/{id} |
| GET | D/components/{id}/variations |
| GET | G/components/{id}/properties; D/components/{id}/properties для обогащения |
| GET | G/components/{id}/deps; D/components/{id}/deps для обогащения |
| GET, POST | D/design-system-components |
| GET, DELETE | D/design-system-components/{id} |
| GET, POST | G/component-deps |
| GET, PATCH | G/component-deps/{id} |
| GET, POST | D/component-reuse-configs |
| GET, PATCH, DELETE | D/component-reuse-configs/{id} |
| GET | D/component-reuse-configs/by-dep/{componentDepId} |
| GET, POST | D/variations |
| GET, PATCH | D/variations/{id} |
| GET | D/variations/{id}/styles |
| GET | D/variations/{id}/properties |
| GET, POST | G/properties |
| GET, PATCH | G/properties/{id} |
| GET, POST | G/property-platform-params |
| GET, PATCH | G/property-platform-params/{id} |
| GET, POST | D/property-variations |
| GET | D/property-variations/{id} |
| GET, POST | D/variation-platform-param-adjustments |
| GET, PATCH, DELETE | D/variation-platform-param-adjustments/{id} |
| GET, POST | D/invariant-platform-param-adjustments |
| GET, PATCH, DELETE | D/invariant-platform-param-adjustments/{id} |
| GET, POST | D/appearances |
| GET, PATCH, DELETE | D/appearances/{id} |
| GET | D/appearances/{id}/variations |
| GET | D/appearances/{id}/editor-model |
| GET | D/appearances/{id}/resolved-properties |
| GET | D/appearances/{id}/token-references |
| POST | D/appearances/{id}/axes |
| DELETE | D/appearances/{id}/axes/{axisId} |
| POST | D/appearances/{id}/axis-order |
| POST | D/appearances/{id}/axes/{axisId}/values |
| DELETE | D/appearances/{id}/axis-values/{valueId} |
| PUT | D/appearances/{id}/axes/{axisId}/value-order |
| PUT, DELETE | D/appearances/{id}/property-values |
| PUT | D/appearances/{id}/state-order |
| POST | D/appearances/new |
| POST | D/appearances/{id}/duplicate |
| GET, POST | D/appearance-variations |
| GET, PATCH, DELETE | D/appearance-variations/{id} |
| GET, POST | D/appearance-variation-values |
| GET, PATCH, DELETE | D/appearance-variation-values/{id} |
| GET, POST | D/styles |
| GET, PATCH, DELETE | D/styles/{id} |
| GET | D/styles/by-variation/{variationId} |
| GET, POST | D/variation-property-values |
| GET, PATCH, DELETE | D/variation-property-values/{id} |
| GET | D/variation-property-values/by-style/{styleId} |
| GET | D/variation-property-values/by-appearance/{appearanceId} |
| GET, POST | D/invariant-property-values |
| GET, PATCH, DELETE | D/invariant-property-values/{id} |
| GET | D/invariant-property-values/by-component/{componentId} |
| GET, POST | G/states |
| GET, PATCH | G/states/{id} |
| GET | G/states/{id}/impact |
| GET | G/state-sets |
| GET | G/state-sets/{id} |
| POST | G/state-sets/resolve |
| GET, POST | D/style-combinations |
| GET, PATCH, DELETE | D/style-combinations/{id} |
| GET, POST | D/style-combinations/{id}/members |
| GET, POST | D/style-combination-members |
| GET, DELETE | D/style-combination-members/{id} |
| GET | D/component-config |
| POST | D/component-config/import |
| POST | D/component-config/export |
| POST | D/component-config/web-adapter |
| POST | D/changes/revert |
| POST | D/changes/revert-by-address |
| POST | D/changes/token-targets |
| POST | D/changes/{changeId}/revert |
| GET | D/events |

#### Scenario: Проверка route manifest

- **WHEN** контрактный тест перечисляет предметные методы и пути
- **THEN** зарегистрированные маршруты MUST совпасть с каноническим набором, OpenAPI и манифестом; дубли MUST отсутствовать

#### Scenario: Доступ через внешний и внутренний префиксы

- **WHEN** системный метод вызывается публично через D либо через самостоятельный `/api/design-systems/{designSystemId}`
- **THEN** сервис MUST применить одинаковую границу системы и DTO; внутренние глобальные маршруты MUST использовать `/api/design-systems/catalog/{resource}`, административные — `/api/admin/...`, без регистрации или нормализации через `/api/ds`
- **AND** детали внутреннего пути MUST NOT попадать в публичный DTO
