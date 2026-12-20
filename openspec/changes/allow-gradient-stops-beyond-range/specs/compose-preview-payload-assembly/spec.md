## ADDED Requirements

### Requirement: Сборщик нормализует градиент перед payload

Сборщик payload превью SHALL приводить стопы градиента к 0–1 по возможности `native-gradient-normalization`
до проверки позиций и записи `stops`: для `COMPOSE` — слои значения `android`, для `WEB` — линейные слои
web-значения (вместо нынешнего зажатия позиции в 0–1). Позиции стопов в payload MUST лежать от 0 до 1, а контракт
`preview-payload.schema.json` MUST NOT меняться.

#### Scenario: Стоп за 100 % в Compose-превью

- **WHEN** значение `android` градиентного токена — слой `linear` с `locations: [0.1393, 2.6994]`
- **THEN** сборщик MUST передать слой со `stops` в позициях 0.1393 и 1 и интерполированным цветом второго стопа
- **THEN** сборщик MUST NOT возвращать диагностику `incompatible_value` для этого токена

#### Scenario: Стоп за 100 % в web-превью

- **WHEN** web-значение токена — `linear-gradient(111deg, #FFFFFF 13.93%, #F31B31 269.94%)`, а платформа — `WEB`
- **THEN** сборщик MUST передать слой со `stops` в позициях 0.1393 и 1 и цветом `#FBB2BAFF` второго стопа, а не
  `#F31B31FF` в позиции 1

#### Scenario: Позиция не число

- **WHEN** среди `locations` слоя есть не число
- **THEN** сборщик MUST вернуть диагностику `incompatible_value`, как и раньше
