## MODIFIED Requirements

### Requirement: Theme fetch normalizes token values

CLI `theme fetch` SHALL convert backend `TokenValue.value` arrays into local JSON values according to token type.

#### Scenario: Color value is written as string

- **WHEN** token type is `color`
- **WHEN** `TokenValue.value` is a JSON array with one string
- **THEN** CLI MUST write the string as the token value

#### Scenario: Typography value is written as object

- **WHEN** token type is `typography`
- **WHEN** `TokenValue.value` is a JSON array whose first item is a JSON object
- **THEN** CLI MUST write the first object as the token value
- **THEN** CLI MUST NOT write an array for that token value

#### Scenario: Shape value is written as object

- **WHEN** token type is `shape`
- **WHEN** `TokenValue.value` is a JSON array whose first item is a JSON object
- **THEN** CLI MUST write the first object as the token value
- **THEN** CLI MUST NOT write an array for that token value

#### Scenario: Font family value is written as object

- **WHEN** token type is `fontFamily`
- **WHEN** `TokenValue.value` is a JSON array whose first item is a JSON object
- **THEN** CLI MUST write the first object as the token value
- **THEN** CLI MUST NOT write an array for that token value

#### Scenario: Gradient value is written as array

- **WHEN** token type is `gradient`
- **THEN** CLI MUST write `TokenValue.value` as a JSON array for that token value
- **THEN** для платформ `ios` и `android` CLI MUST записать слои после нормализации стопов по возможности
  `native-gradient-normalization`, а для `web` — значение без изменений

#### Scenario: Стоп за 100 % на iOS

- **WHEN** значение `ios` токена — слой `linear` с `locations: [0.1393, 2.6994]`
- **THEN** CLI MUST записать в `ios/ios_gradient.json` слой с `locations: [0.1393, 1]` и интерполированным
  цветом последнего стопа

#### Scenario: Пометка о нормализации в meta.json

- **WHEN** нормализация изменила значение `ios` или `android` градиентного токена хотя бы в одном режиме
- **THEN** CLI MUST дописать в `description` этого токена и режима в `meta.json` пометку
  `Градиент нормализован для iOS и Android` (без точки в конце), даже если изменилась одна платформа: отдельно, если
  описание пустое или из пробелов, иначе через пробел после описания без конечных пробелов (если оно не оканчивается
  на `.`, `!` или `?`, перед пробелом ставится точка)
- **THEN** CLI MUST NOT менять описание токенов, значения которых нормализация не изменила, и описание токена
  в ds-service

#### Scenario: Web со стопом за 100 %

- **WHEN** значение `web` токена содержит стоп `269.94%`
- **THEN** CLI MUST записать в `web/web_gradient.json` строку без изменений

#### Scenario: Shadow value is written as array

- **WHEN** token type is `shadow`
- **THEN** CLI MUST write `TokenValue.value` as a JSON array for that token value

#### Scenario: Invalid token value shape fails

- **WHEN** `TokenValue.value` does not match the expected JSON shape for the token type
- **THEN** CLI MUST return deterministic failure output
- **THEN** CLI MUST NOT write partial theme files
