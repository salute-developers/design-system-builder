## ADDED Requirements

### Requirement: Хранение OKLCH-палитры

ds-service SHALL хранить OKLCH-палитру отдельно от HEX-палитры `palette`. Ключ строки — тип, растяжка и ступень (`type`, `shade`, `saturation`), и он SHALL быть уникальным. Значение SHALL храниться строкой CSS `oklch(L% C H)` без преобразования; строка SHALL хранить позицию в файле дизайнеров. Миграция Flyway SHALL заполнять палитру растяжками `general` из файла дизайнеров: 20 растяжек, 306 ступеней.

#### Scenario: Данные после миграции

- **WHEN** миграция применена к базе
- **THEN** OKLCH-палитра MUST содержать `general.red.500 = "oklch(62.62% 0.2416 21.07)"`, растяжку `general.violet` и ступени `general.gray.125` и `general.gray.175`
- **THEN** OKLCH-палитра MUST содержать 306 строк

#### Scenario: HEX-палитра не меняется

- **WHEN** миграция применена к базе со строками `palette`
- **THEN** строки `palette`, ссылки `token_values.palette_id` и копии шаблонов тем MUST остаться прежними

### Requirement: Чтения HEX-палитры не видят OKLCH

Все существующие чтения и изменения таблицы `palette` SHALL работать только с HEX-палитрой: значения токенов и проверка `palette_id`, создание темы (копия шаблона), палитра темы и превью цветов тем, раскрытие ссылок `[type.shade.step]`, `GET …/design-systems/{designSystemId}/palette`, `GET …/catalog/palette/{id}`, `GET …/catalog/palette/by-type/{type}`, создание, изменение и удаление строк каталога. Эти маршруты SHALL NOT читать параметр `colorSpace`.

#### Scenario: Тема создаётся из HEX

- **WHEN** после миграции создаётся новая тема
- **THEN** шаблон палитры темы MUST содержать только строки HEX-палитры

#### Scenario: Ссылка токена раскрывается в HEX

- **WHEN** значение токена ссылается на `[general.red.500]`
- **THEN** сервер MUST раскрыть ссылку значением HEX-палитры

### Requirement: Цветовое пространство каталога палитры

`GET /api/design-systems/catalog/palette` SHALL принимать необязательный параметр `colorSpace` со значениями `hex` и `oklch`. Без параметра и с `hex` ответ SHALL быть прежним: строки HEX-палитры. С `oklch` ответ SHALL содержать строки OKLCH-палитры в том же DTO `Palette` (`id`, `type`, `shade`, `saturation`, `value`, `createdAt`, `updatedAt`). Право доступа SHALL оставаться `tokens:read`.

#### Scenario: OKLCH-палитра

- **WHEN** клиент с правом `tokens:read` вызывает `GET /api/design-systems/catalog/palette?colorSpace=oklch`
- **THEN** сервис MUST ответить `200` и списком из 306 строк, где у строки `general.red.500` поле `value` равно `"oklch(62.62% 0.2416 21.07)"`
- **THEN** строки MUST идти в порядке файла дизайнеров: первая — `general.red.1000`, последняя — `general.gray.50`

#### Scenario: Прежний ответ без параметра

- **WHEN** клиент вызывает `GET /api/design-systems/catalog/palette` без `colorSpace`
- **THEN** сервис MUST вернуть строки HEX-палитры, как до изменения

#### Scenario: Строку OKLCH нельзя изменить через каталог

- **WHEN** клиент вызывает `GET`, `PATCH` или `DELETE …/catalog/palette/{id}` с `id` строки OKLCH-палитры
- **THEN** сервис MUST ответить `404`, как на неизвестный `id`

#### Scenario: Неизвестное цветовое пространство

- **WHEN** клиент передаёт `colorSpace=rgb`
- **THEN** сервис MUST ответить `400` с кодом ошибки `INVALID_COLOR_SPACE`

#### Scenario: Без права чтения токенов

- **WHEN** клиент без `tokens:read` вызывает `GET /api/design-systems/catalog/palette?colorSpace=oklch`
- **THEN** сервис MUST отказать так же, как на чтение HEX-палитры
