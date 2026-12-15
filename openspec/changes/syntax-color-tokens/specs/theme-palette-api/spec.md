## MODIFIED Requirements

### Requirement: Группа токена

Цветовой токен SHALL принадлежать ровно одной группе палитры темы.

#### Scenario: Выбор группы токена

- **WHEN** определяется группа цветового токена темы
- **THEN** Принадлежность SHALL задаваться явной
привязкой; для токена без привязки SHALL применяться группа по умолчанию по правилу имени без префикса
режима: начинается с `data.` — `data`; начинается с `syntax.` — `syntax`; последний сегмент содержит `accent` или `promo` — `accent`;
содержит `positive`, `negative`, `warning` или `info` — `status`; иначе — `neutral`. Правило по умолчанию
SHALL NOT выбирать пользовательскую группу. Результат правила MUST совпадать с эталоном
`js/apps/client/src/modules/palette/fixtures/palette-golden.json`.

#### Scenario: Группа по умолчанию

- **WHEN** у токенов `data.default.yellow-hover`, `syntax.default.pink`, `surface.default.transparent-accent-hover`, `text.default.promo`, `outline.default.positive-minor`, `text.default.primary` нет привязки
- **THEN** их группы MUST быть соответственно системные `data`, `syntax`, `accent`, `accent`, `status`, `neutral` с `assignment = "default"`

#### Scenario: Явная привязка

- **WHEN** редактор отправляет `PUT /api/design-systems/{designSystemId}/tenants/{tenantId}/palette/token-groups/{tokenId}` с `{ "groupId": "<id группы Avatars>", "editRevision": 5 }`
- **THEN** `ds-service` MUST вернуть `{ editRevision: 6, value: { tokenId, tokenName, groupId, assignment: "explicit" } }`
- **THEN** связи токена MUST учитываться в группе «Avatars», а его цвет MUST вычисляться по её экземплярам растяжек

#### Scenario: Сброс привязки

- **WHEN** тело содержит `{ "groupId": null }`
- **THEN** явная привязка MUST быть удалена, а токен MUST вернуться к группе по умолчанию

#### Scenario: Некорректная привязка

- **WHEN** токен не является цветовым токеном дизайн-системы темы или группа принадлежит другой теме
- **THEN** `ds-service` MUST вернуть `404`
