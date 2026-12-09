## 1. Миграция

- [x] 1.1 `V44__component_seed_upgrades.sql`: таблица операций (VALUES, построена разовым скриптом из сидов `origin/dev` и ветки без CodeArea и шаблонов поправок); изменения, удаления с поправками, удаление связей свойства с вариацией, добавление пересечений с участниками — редакциями активного черновика; `MIGRATION_COUNT` (отпечаток схемы как в `dev`)
- [x] 1.2 Удалить `ComponentSeedUpgrade`, `ComponentSeedUpgrades`, ресурс `component-seed-upgrades`, скрипт и их тесты
- [x] 1.3 Удалить `ViewAxisBackfill`, `ViewAxisBackfillStartup` и запуск в ds-service и монолите вместе с тестами задачи
- [x] 1.4 `fix-visual-parity-findings/proposal.md`: вместо ручной SQL-команды ссылка на это изменение
- [x] 1.5 `GeneratedDesignSystemComponentInitializer`: объявления пересечений сидов, как у импорта; `ComponentConfigRoundTripHttpPostgresIntegrationTest` снова без обновлений; `ComposeBaselineHttpPostgresIntegrationTest`: два пакетных чтения участников (Compose и Web)

## 2. Проверка

- [x] 2.1 Интеграционный тест Postgres `ComponentSeedUpgradesMigrationPostgresIntegrationTest`: дизайн-система на прежних значениях, SQL миграции по сценариям спеки (кроме копии конфигурации), ключи пересечений в порядке `java.util.UUID`, повторное выполнение ничего не пишет
- [x] 2.2 `cd backend-kt && JAVA_TOOL_OPTIONS=-Dapi.version=1.44 ./gradlew verifyFast`, интеграционные тесты миграции и Flyway, `ResourceIntegrityTest`
- [x] 2.3 [внешняя проверка] До выкатки: запрос только на чтение на dev и prod — число дизайн-систем и строк, совпадающих с прежним сидом (2026-12-10: dev — 18 дизайн-систем с компонентами из операций, prod — 32; все строки Button, IconButton, Checkbox, Radiobox, Switch, Slider, Steps, LinkButton, Link и значения чипов Combobox совпадают с прежним сидом; Breadcrumbs: на обоих стендах в 7 дизайн-системах `breadcrumbsStyle` — ссылка на токен `screen-s.body.*.bold`, а не литерал сида, эти 28 строк миграция оставит; у RatingInput пересечений `valueGap` нет ни в одной конфигурации — dev 19, prod 48)
- [ ] 2.4 `openspec validate upgrade-component-seeds --strict`; независимое ревью изменения с кодом
