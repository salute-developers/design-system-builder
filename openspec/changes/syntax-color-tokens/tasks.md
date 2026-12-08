## 1. Сиды и группы

- [x] 1.1 `component-seeds.json`: CodeArea `syntax*` → токены `syntax.default.*` в конфигурациях `default` и `has-wrapper`; контрольные суммы в `ComponentSeedsResourceTest` и `backend-kt/app/contracts/resources.sha256.json`; справочник токенов, значения и раздел групп `Syntax` — как в `dev` (#208), без правок
- [x] 1.2 ds-service: правило `syntax.` → `SYNTAX` в `DefaultPaletteGroups.groupFor`; эталон палитры `palette-golden.json` и `PaletteGoldenTest`; MODIFIED-дельты требований `theme-palette-api` «Группа токена» и `theme-palette-editor` «Группа токена в палитре задаётся привязкой или правилом имени»
- [x] 1.3 Клиент: `syntax.` → `syntax` в `defaultGroupForToken`, `syntax` в `STATEFUL_GROUPS`, `syntax: 'stroke'` в `sectionToFormulaMap`; тест: формула даёт `-hover`/`-active` sdds_serv для всех 24 базовых цветов в обоих режимах

## 2. Дописывание в существующие дизайн-системы

- [x] 2.1 `V43__syntax_tokens_backfill.sql`: служебная таблица `syntax_tokens_backfill` и строки всех дизайн-систем; пересчитать `FINAL_FINGERPRINT` в `FlywayAdoptionIntegrationTest`
- [x] 2.2 `SyntaxThemeTokens` (feature-themes): отсутствующие токены `syntax.*` в черновик, раздел `Syntax` в группах токенов, если группы есть; значения тем из сида — ссылка на палитру как `palette_id` (и в основе создания), литерал как `value`; общая функция досоздания строк глобальной палитры, вынесенная из `GeneratedTenantTokenValueInitializer`; основы создания для тем черновика
- [x] 2.3 `CodeAreaSyntaxTokenBinding` (feature-components): ссылки CodeArea только для литералов прежнего сида без `alpha`, поправок и значений состояний у свойства стиля
- [x] 2.4 `SyntaxTokensBackfill` и `launchSyntaxTokensBackfill` (по образцу `ViewAxisBackfill`): транзакция на дизайн-систему, отметка `completed_at`, ошибки в журнал сервиса; запуск в ds-service и в монолите `backend-kt/app`
- [x] 2.5 Интеграционный тест Postgres: новая дизайн-система (токены, значения как в сиде, ссылки CodeArea); старая дизайн-система с опубликованной версией — токены, значения (у базовых цветов `palette_id` не пустой, у состояний литералы) и раздел `Syntax` в черновике, публикация не изменилась, пользовательское значение CodeArea сохранено, основы создания только у темы черновика, повторный запуск ничего не пишет; удалённый токен не возвращается; удалённая дизайн-система отмечается без записи

## 3. Проверка

- [x] 3.1 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew verifyFast`, интеграционные тесты дописывания, `FlywayAdoptionIntegrationTest`, `InProcessChatToolsIntegrationTest`; `js/apps/client`: `npm test`, `npm run build`
- [ ] 3.2 [внешняя проверка] До выкатки: запросом только на чтение на dev и prod — число дизайн-систем, созданных после #208, у которых правились шкалы группы `Neutral`; результат в итогах
- [x] 3.3 Локальный стенд (после `setup-local.sh --reset` на актуальной ветке): новая дизайн-система `parity7` — 72 токена `syntax.*` в группе палитры `Syntax` (`GET …/palette`); существующие дизайн-системы проверены на стенде до актуализации (6 из 7 дописаны, удалённая отмечена) и интеграционными тестами на значениях #208 (ссылки на палитру)
- [x] 3.4 Сравнение CodeArea со Storybook sdds-serv на новой и на дописанной дизайн-системе: цвета подсветки совпадают в светлой и тёмной теме
- [x] 3.5 `openspec validate syntax-color-tokens --strict`; независимое ревью изменения с кодом (код дописывания и CodeArea — ревью до актуализации; спека после #208 — повторное ревью)
