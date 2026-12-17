## 0. Зависимость

- [x] 0.1 Выполнить раздел 4в change `add-palette-fetch-generate`: базовый режим `palette fetch` читает `GET …/design-systems/catalog/palette`

## 1. ds-service: таблица и данные

- [x] 1.1 Работа от свежего `origin/dev`; номер миграции — следующий свободный (сейчас `V55`)
- [x] 1.2 Миграция `V<N>__palette_oklch.sql`: таблица `palette_oklch` (`palette_type`, `timestamp` без зоны, `CHECK (value LIKE 'oklch(%')`, `position`, уникальный ключ `(type, shade, saturation)`) и 306 строк `general` из `generalOklch.json` со значениями как есть и позицией по порядку файла (SQL генерируется скриптом из файла и проверяется по числу строк)
- [x] 1.3 Поднять `MIGRATION_COUNT` в `FlywayPostgresIntegrationTest`, проверить `BEFORE_DATA_MIGRATIONS` и `BEFORE_DATA_MIGRATION_COUNT` в `FlywayAdoptionIntegrationTest`
- [x] 1.4 Интеграционный тест миграции на Postgres: 306 строк, `general.red.500`, `violet`, `gray.125`/`gray.175`; строки `palette` и `token_values.palette_id` не изменились

## 2. ds-service: чтение

- [x] 2.1 Домен `PaletteColorSpace` (`hex`, `oklch`) и порт `OklchPaletteRepository.list()`
- [x] 2.2 `PaletteOklchTable` и `ExposedOklchPaletteRepository` (`ORDER BY position`); привязка в `TokensModule`
- [x] 2.3 `ListPaletteUseCase.execute(context, colorSpace)`: `HEX` — прежнее поведение, `OKLCH` — строки `palette_oklch` с тем же правом `tokens:read`
- [x] 2.4 `PaletteRoutes`: `colorSpace` у `GET …/catalog/palette`, неизвестное значение — `400 INVALID_COLOR_SPACE`; остальные маршруты палитры параметр не читают
- [x] 2.5 Тесты: use case (оба пространства, отказ без права), HTTP на Postgres (`?colorSpace=oklch` — 306 строк в порядке файла, без параметра — HEX, `rgb` — 400, `GET`/`PATCH`/`DELETE …/catalog/palette/{id}` с id OKLCH-строки — 404, новая тема копирует только HEX-шаблон)
- [x] 2.6 `openapi/documentation.yaml`: параметр `colorSpace` (enum `hex`/`oklch`) и ответ `400` у `GET …/catalog/palette`; каталог остаётся закрытым для анонимного чтения; `OpenApiDocumentResourceTest` проходит

## 3. frontend-kt

- [x] 3.1 `feature-theme` домен: `PaletteColorSpace` и разбор значения с ошибкой, называющей допустимые варианты
- [x] 3.2 `HttpRemoteThemeDataSource.fetchBasePalette`: `colorSpace=oklch` в запросе каталога только для OKLCH
- [x] 3.3 `FetchPaletteUseCase`: пространство из `FetchPaletteCommand.colorSpace`, без флага — `hex`; разбор значения и сочетание тема (`--tenant` или `palette.tenant`) + `oklch` проверяются до `resolveThemeRuntime`; проверка непустого ответа и префикса `oklch(`; пространство в `FetchPaletteResult.Fetched`
- [x] 3.4 `FetchPaletteUseCase.validate(command)`: та же проверка без сети для `ds fetch`
- [x] 3.5 `:cli`: флаг `--color-space hex|oklch` у `palette fetch` и `ds fetch`; `ds fetch` вызывает `validate` до загрузки темы, ошибка — код 1 без запросов и записи; вывод `Palette: base (oklch)`; флаг не пишется в конфиг, в том числе созданный с `--destination`
- [x] 3.6 Тесты: `FetchPaletteUseCaseTest` (флаг и `hex` по умолчанию, неизвестное значение без сети, тема + `oklch` без сети, ответ старого сервера без записи); `DsBuilderCliTest` (`palette fetch --color-space oklch` пишет OKLCH и не меняет конфиг, `ds fetch --color-space oklch`, `ds fetch` без флага — HEX, `palette.tenant` + `--color-space oklch` и `--color-space rgb` в `ds fetch` — код 1 без запросов и файлов)
- [x] 3.7 `cli/USAGE.md`: флаг `--color-space` у `palette fetch` и `ds fetch`, ограничение для тем, вывод
- [x] 3.8 `ds fetch` с явным `--color-space` передаёт `skipBaseWithoutSignIn = false`; справка `--color-space` у `ds fetch` говорит, что без входа флаг требует вход; тест — анонимный `ds fetch --color-space oklch` завершается с кодом 1 ошибкой входа, темы и компоненты записаны

## 4. Локальные проверки

- [x] 4.1 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew verifyFast` и `integrationTest` ds-service (Postgres-тесты миграции и ручки)
- [x] 4.2 `cd frontend-kt && ./gradlew build`
- [x] 4.3 `openspec validate add-oklch-palette --strict`
- [ ] 4.4 Локальный стенд: пересобрать backend, `dsbuilder palette fetch --color-space oklch` для `check253` даёт 20 растяжек с `violet`; `palette generate --platform react -- --package` и сборка пакета проходят, в `src/palette/index.ts` строки `oklch(...)`
- [ ] 4.5 Локальный стенд: `palette fetch` без флага по-прежнему даёт HEX-палитру целиком; `--tenant` + `--color-space oklch` — ошибка без записи

## 5. Внешние проверки до архивации

- [ ] 5.1 [внешняя проверка] После выкладки ds-service на дев-стенд: `GET …/catalog/palette?colorSpace=oklch` отвечает 306 строками; `dsbuilder palette fetch --color-space oklch` пишет OKLCH-палитру
- [ ] 5.2 Архивировать после `add-palette-fetch-generate`: тот создаёт capability `cli-palette`
