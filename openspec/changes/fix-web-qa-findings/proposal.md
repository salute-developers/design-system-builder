## Why

Тестировщик проверил 14 web-компонентов в редакторе и превью. Часть свойств редактируется, но не видна ни в превью, ни в собранном пакете. Часть элементов нельзя показать в превью, хотя их свойства есть в редакторе. Разбор по коду показал три группы причин: значения сидов, которые всегда перекрывает другая вариация или связанный компонент; ошибки и пробелы story web-плагина; дефекты ядра plasma-new-hope. Это изменение исправляет первые две группы. Ядро в него не входит.

## What Changes

- **Сиды SegmentGroup.** `groupFilledBackgroundColor` задан и в `view` (`text.default.accent`, текстовый токен), и в `filledBackground` (`surface.default.transparent-secondary`). Генератор и превью DS Builder применяют `view` последней, поэтому при заливке всегда виден текстовый токен из `view`, а правка в `filledBackground` не действует. В sdds-serv порядок обратный: действует `filledBackground`. Значения `view` и привязка свойства к `view` удаляются; после этого заливка выглядит как в sdds-serv, у существующих дизайн-систем фон заливки меняется на `transparent-secondary`.
- **Сиды Steps.** `dividerColor` (вариация `view`) и шесть свойств `completed*` (вариация `itemView`) задаёт и Steps, и вложенный StepItem. StepItem — отдельный сконфигурированный компонент: в каждом своём `view` он задаёт все семь свойств на своём элементе и перекрывает значения Steps. Значения у Steps и их привязки удаляются, свойства настраиваются в StepItem.
- Повторный `seeds:update` этих компонентов вернул бы расхождение, поэтому оба случая закрепляются тестом ресурса сидов `ComponentSeedsResourceTest`, как чипы Combobox.
- **Миграция `V52__component_seed_overlaps.sql`** переносит те же удаления в черновики существующих дизайн-систем по правилам `upgrade-component-seeds`: удаляется только значение, равное прежнему сиду, без значений состояний; привязка удаляется, когда значений и пересечений свойства в вариации не осталось.
- **Story web-плагина (plasma, `packages/sdds-preview-web-plugin`):**
  - Steps и StepItem: аргумент загрузки передаётся ядру как `hasLoader`; аргумент «пройденные шаги» показывает цвета пройденного шага и линии;
  - Select, Combobox, InformationWrapper: подсказка показывается только при `hasHint`, как в Storybook;
  - TextFieldGroup: аргументы подписи (`label`, `labelPlacement`) и чипов у полей группы;
  - Tabs: аргумент с текстом вкладок;
  - SegmentGroup: аргумент вида счётчика вместо закреплённого `positive`.
- **Выбор истории web-плагина** переносится из угла над превью в первую строку секции «Предпросмотр» инспектора. Слой с iframe плагина стоит поверх области превью (`position: fixed`) и с самого появления выбора закрывал его: истории `Multiple`, `Complex`, `DragAndDrop` и другие (у 23 компонентов) в интерфейсе были недоступны.
- Ответ тестировщику по всем замечаниям: что исправлено, что не дефект и где это найти в превью, что требует правки ядра или решения продукта.

## Capabilities

### New Capabilities

- `web-seed-overridden-values`: сиды web-компонентов не задают значений, которые всегда перекрывает другая вариация того же компонента или связанный компонент; перенос удаления в существующие дизайн-системы.

### Modified Capabilities

- `web-preview-plugin`: аргументы story Steps, Select, Combobox, InformationWrapper, TextFieldGroup, Tabs и SegmentGroup управляют теми пропсами ядра, которые обещают.
- `component-editor-workbench`: выбор истории web-плагина — первая строка секции «Preview», а не элемент над холстом.

## Impact

- `backend-kt/ds-service`:
  - `feature-components`: `component-seeds.json` (SegmentGroup, Steps), `web-seed-requirements.json` (сумма сидов, свойства Steps), тест ресурса сидов;
  - `runtime`: миграция `V52__component_seed_overlaps.sql`, её интеграционный тест, счётчики миграций в тестах Flyway.
- `backend-kt/app`: контрольные суммы ресурсов `contracts/resources.sha256.json`.
- `js/apps/client`: выбор истории в инспекторе (`ComponentEditorPreview`, `storyArgs`, `InspectorStoryArgs`, `ComponentInspector`), его тесты и выбор истории в инструменте сравнения `tests/parity/builder.ts`. `js/cli` не затронут.
- plasma `packages/sdds-preview-web-plugin`: story Steps, Select, Combobox, InformationWrapper, TextFieldGroup, Tabs, Segment; новая сборка архива и публикация на дев-стенд. Архив в `local-dev` DS Builder обновляется отдельной задачей.
- Стенды dev и prod: при выкатке черновики существующих дизайн-систем получают системные удаления; у SegmentGroup с заливкой меняется видимый фон. До выкатки — проверка только на чтение.
- `frontend-kt`: не затронут.
- Не входит: дефекты ядра (свойства тултипа событий DateTimePicker без двоеточия в `CalendarGrid.styles.ts`, фон выбранного disabled-пункта SegmentGroup на hover, hover-фон выбранного пункта в одиночном выборе), отображение начертаний `var(--plasma-typo-…)` в редакторе (у 12 компонентов, решение продукта), 
