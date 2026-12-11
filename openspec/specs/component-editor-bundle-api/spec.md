# component-editor-bundle-api Specification

## Purpose
Определяет единый ответ ds-service с данными выбранного компонента для редактора, его состав, версионную границу и право чтения.

## Requirements
### Requirement: ds-service отдаёт данные одного компонента для редактора одним запросом

ds-service SHALL обслуживать `GET /api/design-systems/{designSystemId}/components/{componentId}/editor-bundle`
с обязательным параметром `platform` (`web` или `compose`) и необязательным `versionId`.

#### Scenario: Условия выполнения — ds-service отдаёт данные одного компонента для редактора одним запросом

- **WHEN** редактор запрашивает данные одного компонента
- **THEN** Ответ
  `ComponentEditorBundleResponse` SHALL содержать данные только этого компонента в этой дизайн-системе
  в тех же DTO, что отдают существующие маршруты:

  - `component` (`ComponentResponse`);
  - `appearances` (`AppearanceResponse`) — оформления компонента в дизайн-системе;
  - `export` (`ExportComponentConfigResponse`) — то же, что `POST /api/design-systems/{designSystemId}/component-config/export` с этой дизайн-системой, платформой и одним компонентом;
  - `properties` (`ComponentPropertySummaryResponse`) — то же, что `GET /api/design-systems/{designSystemId}/components/{componentId}/properties`;
  - `platformParams` (`PropertyPlatformParamResponse`) — параметры только этих свойств;
  - `propertyVariations` (`PropertyVariationResponse`) — связи только этих свойств; пустой список для `compose`;
  - `variations` (`ComponentVariationSummaryResponse`) — то же, что `GET /api/design-systems/{designSystemId}/components/{componentId}/variations`;
  - `styles` — то же, что `GET /api/design-systems/{designSystemId}/components/{componentId}/styles`;
  - `webAdapter` (`ComponentWebAdapterEntryResponse` или `null`) — запись компонента из `POST /api/design-systems/{designSystemId}/component-config/web-adapter`; `null` для `compose`;
  - `dependencies` (`ComponentDependencyResponse`) — связи, где компонент родитель или дочерний;
  - `dependencyComponents` (`ComponentResponse`) — компоненты по другую сторону этих связей, привязанные к той же дизайн-системе и той же платформе.

  Маршрут SHALL требовать право `components:variations:read` и SHALL быть описан в
  `app/src/main/resources/openapi/documentation.yaml` и `contracts/route-manifest.json`.
  Формы ответов существующих маршрутов SHALL сохраняться; их системные пути SHALL соответствовать `design-system-request-scope`.


#### Scenario: Web-компонент привязан к дизайн-системе

- **WHEN** участник проекта запрашивает `editor-bundle` Web-компонента `Button`, привязанного к дизайн-системе, с `platform=web`
- **THEN** ds-service MUST вернуть `200` и `ComponentEditorBundleResponse`
- **THEN** каждое поле ответа MUST совпадать с ответом соответствующего существующего маршрута, отфильтрованным до этого компонента, его свойств и этой дизайн-системы

#### Scenario: Compose-компонент

- **WHEN** запрашивается `editor-bundle` Compose-компонента с `platform=compose`
- **THEN** `export` MUST содержать экспорт для платформы `compose`
- **THEN** `propertyVariations` MUST быть пустым, а `webAdapter` MUST быть `null`

#### Scenario: Компонент другой платформы, не привязан или недоступен

- **WHEN** компонент не привязан к дизайн-системе, его платформа не совпадает с `platform`, либо дизайн-система или компонент недоступны проекту
- **THEN** ds-service MUST вернуть `404` без данных компонента

#### Scenario: Некорректная платформа

- **WHEN** `platform` отсутствует или не равен `web` либо `compose`
- **THEN** ds-service MUST вернуть `400`

#### Scenario: Чтение опубликованной версии

- **WHEN** запрос содержит `versionId` опубликованной версии дизайн-системы проекта
- **THEN** оформления, вариации, стили и экспорт MUST соответствовать этой версии так же, как у существующих маршрутов с тем же `versionId`

#### Scenario: Нет права чтения

- **WHEN** у вызывающего нет права `components:variations:read`
- **THEN** ds-service MUST вернуть `403`

### Requirement: editor-bundle отдаёт признак состояний и доступные состояния

`ComponentEditorBundleResponse` SHALL содержать у каждого элемента `properties` поле `stateSupport` (как в
`ComponentPropertySummaryResponse`) и SHALL содержать список `states` (`ComponentStateResponse` с `id`, `name` и
`componentId`). В список входят все общие состояния и собственные состояния этого компонента в порядке их
создания. Собственное состояние с именем общего («тень») в список
MUST NOT входить: по имени находится общее. Изменение SHALL быть отражено в `openapi/documentation.yaml`.

#### Scenario: Состояния компонента с собственными состояниями

- **WHEN** запрашивается `editor-bundle` Compose-компонента `DropZone` с состоянием `dragging-over`
- **THEN** `states` MUST содержать `dragging-over` и все общие состояния
- **THEN** `states` MUST NOT содержать состояний других компонентов, в том числе с тем же именем
- **WHEN** у Compose `TextField` есть собственный `disabled`, а в общем словаре тоже есть `disabled`
- **THEN** `states` MUST содержать только общий `disabled`

#### Scenario: Признак у свойства

- **WHEN** у свойства задан признак со списком `pressed`, `hovered` и `combinations: false`
- **THEN** элемент `properties` MUST содержать `"stateSupport": { "stateIds": [<id pressed>, <id hovered>], "combinations": false }`
- **THEN** каждый идентификатор из `stateIds` MUST присутствовать в `states` бандла
- **WHEN** признак не задан
- **THEN** элемент MUST содержать `"stateSupport": null`
