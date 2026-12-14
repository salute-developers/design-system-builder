## 1. Сиды

- [x] 1.1 `component-seeds.json`: у SegmentGroup удалить значения `groupFilledBackgroundColor` в `view` (`clear`, `filled`) и привязку к `view`; у Steps — значения и привязки `dividerColor` к `view` и шести `completed*` к `itemView` (28 значений, 8 привязок)
- [x] 1.2 `ComponentSeedsResourceTest`: закрепить отсутствие лишних значений и привязок SegmentGroup и Steps и полноту семи свойств в каждом `view` StepItem
- [x] 1.3 `web-seed-requirements.json` (сумма сидов, свойства Steps по сидам), контрольные суммы в `ComponentSeedsResourceTest` и `backend-kt/app/contracts/resources.sha256.json`

## 2. Миграция

- [x] 2.1 `V52__component_seed_overlaps.sql`: таблица операций (удаление значений, равных прежнему сиду, и привязок) по механизму `V47`; для SegmentGroup `require_values_in = filledBackground`
- [x] 2.2 Интеграционный тест миграции (в `ComponentSeedUpgradesMigrationPostgresIntegrationTest`): нетронутые значения удалены с автором `system`, изменённое пользователем осталось вместе с привязкой, конфигурация без значений в `filledBackground` не тронута, повторный запуск ничего не пишет, опубликованная версия не изменилась
- [x] 2.3 Счётчики миграций в тестах Flyway
- [ ] 2.4 [внешняя проверка] До выкатки: запрос только на чтение на dev и prod — сколько значений совпадает с прежним сидом
- [x] 2.5 По ревью: строки с действующей платформенной поправкой не удаляются; сценарий в интеграционном тесте

## 3. Story web-плагина (plasma)

- [x] 3.1 Steps и StepItem: `hasLoader={loading}`, аргумент `completedSteps`
- [x] 3.2 Select, Combobox (все истории), InformationWrapper: подсказка только при `hasHint`
- [x] 3.3 TextFieldGroup: аргументы `label`, `labelPlacement`, `hasChips`
- [x] 3.4 Tabs: аргумент `labels`, неактивная — третья вкладка
- [x] 3.5 SegmentGroup: аргумент `counterView`
- [x] 3.6 Тесты плагина на новые аргументы (`test/storyArgs.test.tsx`); `npm test` (268), `npm run lint`, `npm run build` проходят; коммит в plasma
- [x] 3.7 `npm run package` (сборка `00a617952ca8`, plasma `15c6274e4c`), архив в `local-dev/web-preview/preview-web-plugin.zip` и блок `web-provenance` в `local-dev/README.md`
- [x] 3.8 [внешняя проверка] Публикация архива на дев-стенд (пробный запуск, затем `--apply`)
- [x] 3.9 По ревью: StepItem интерактивен (`onChange`), число шагов Steps и StepItem ограничено 20; тесты (270); архив пересобран (сборка `af94c43c95cd`, plasma `54f5b697d8`)
- [ ] 3.10 [внешняя проверка] Публикация последней сборки архива на дев-стенд — по команде
- [x] 3.11 Ревью, второй раунд: `disabled` входит в каждое построение шагов `useSteps`; тесты (272)
- [x] 3.12 Архив пересобран (сборка `692ae8a83bdf`, plasma `002521695b`), `local-dev` обновлён

## 4. Выбор истории

- [x] 4.1 `StoryArgs.stories`; выбор «История» первой строкой секции «Предпросмотр» (`InspectorStoryArgs`), элемент над превью удалён; тесты `ComponentEditorPreview.web.test.tsx`
- [x] 4.2 Инструмент сравнения выбирает story списком в инспекторе; `parity:types`, `parity:unit`
- [x] 4.3 `tsc -b`, тесты клиента (263), Strictacode `javascript-client`
- [x] 4.4 По ревью: список «История» хранится отдельно от описания, показывает выбранную историю во время `describe` и остаётся после ошибки; тесты
- [x] 4.5 Ревью, второй раунд: описание действует только для выбранной истории; поля и аргументы прежней истории до ответа `describe` скрыты; тест

## 5. Проверка и ответ

- [ ] 5.1 `openspec validate fix-web-qa-findings --strict`; независимое ревью изменения с кодом
- [x] 5.2 `verifyFast` бэкенда, интеграционные тесты миграций и сидов, Strictacode backend
- [x] 5.3 Ответ тестировщику по всем замечаниям: исправлено, не дефект, дефект ядра, нужен повтор, решение продукта
