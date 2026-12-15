## 1. Сиды и группы

- [x] 1.1 `component-seeds.json`: CodeArea `syntax*` → токены `syntax.default.*` в конфигурациях `default` и `has-wrapper`; контрольные суммы в `ComponentSeedsResourceTest` и `backend-kt/app/contracts/resources.sha256.json`; справочник токенов, значения и раздел групп `Syntax` — как в `dev` (#208), без правок
- [x] 1.2 ds-service: правило `syntax.` → `SYNTAX` в `DefaultPaletteGroups.groupFor`; эталон палитры `palette-golden.json` и `PaletteGoldenTest`; MODIFIED-дельты требований `theme-palette-api` «Группа токена» и `theme-palette-editor` «Группа токена в палитре задаётся привязкой или правилом имени»
- [x] 1.3 Клиент: `syntax.` → `syntax` в `defaultGroupForToken`, `syntax` в `STATEFUL_GROUPS`, `syntax: 'stroke'` в `sectionToFormulaMap`; тест: формула даёт `-hover`/`-active` sdds_serv для всех 24 базовых цветов в обоих режимах

## 2. Дописывание в существующие дизайн-системы

- [x] 2.1 `V46__syntax_tokens_backfill.sql` — SQL без служебной таблицы: данные сида таблицами значений; токены, раздел `Syntax`, значения тем (`palette_id` или `value`, досоздание строк палитры), основы создания для тем черновика и ссылки CodeArea — редакциями активного черновика
- [x] 2.2 Удалить `SyntaxTokensBackfill`, `SyntaxThemeTokens`, `CodeAreaSyntaxTokenBinding` и их запуск в ds-service и монолите (`ensureSeedPaletteRows` остаётся общей функцией инициализатора тем)
- [x] 2.3 Интеграционный тест Postgres `SyntaxTokensMigrationPostgresIntegrationTest`: SQL миграции на дизайн-системе до изменения (сценарии из design.md), значения дописанных тем совпадают со значениями темы, созданной приложением; `FlywayAdoptionIntegrationTest` не считает дописанные значения фикстуры

## 3. Проверка

- [x] 3.1 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew verifyFast`, интеграционные тесты миграции, `FlywayAdoptionIntegrationTest`, `InProcessChatToolsIntegrationTest`; `js/apps/client`: `npm test`, `npm run build`
- [x] 3.2 [внешняя проверка] До выкатки: запросом только на чтение на dev и prod — число дизайн-систем, созданных после #208, у которых правились шкалы группы `Neutral`; результат в итогах (2026-12-10: dev — 24 живые дизайн-системы, 2 уже с токенами `syntax.*`; prod — 37 и 10; растяжек amber, orange, pink, spring, skyBlue, red в группе `Neutral` и правок группы `Syntax` нет ни на одном стенде — цвета подсветки не изменятся)
- [ ] 3.3 Локальный стенд (после `setup-local.sh --reset` на актуальной ветке): новая дизайн-система — 72 токена `syntax.*` в группе палитры `Syntax` (`GET …/palette`)
- [x] 3.4 Сравнение CodeArea со Storybook sdds-serv на новой и на дописанной дизайн-системе: цвета подсветки совпадают в светлой и тёмной теме
- [ ] 3.5 `openspec validate syntax-color-tokens --strict`; независимое ревью изменения с кодом (код дописывания и CodeArea — ревью до актуализации; спека после #208 — повторное ревью)
