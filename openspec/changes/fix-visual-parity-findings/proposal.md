## Why

Отчёт сравнения превью билдера со Storybook sdds-serv (`visual-parity-report`, `npm run parity`) находит расхождения, часть которых — ошибки данных билдера: шаблонов `web-adapter.json` и сидов ds-service. Чинить их по одному change на правку дорого; этот change собирает исправления находок пачкой.

В пачку берутся только расхождения с видимой разницей. Токены темы в сидах (скругления, тени, цвета) не заменяются литералами sdds-serv, а расхождения, которых не видно (радиус больше половины высоты у «таблетки», рамка цвета заливки), не правятся.

## What Changes

- **Button, отступ иконки слева.** Шаблон `iconMargin → buttonLeftContentMargin` в `js/cli/src/data/web-adapter.json` записан тремя значениями (`0 $1 -0.125rem`): по правилам CSS `-0.125rem` уходит в нижний отступ, а левый становится равен правому. Исправляется на `0 $1 0 -0.125rem`, как в sdds-serv; так же — шесть копий шаблона в поправках `adjust` Button в сидах. Тест web-маппинга закрепляет оба отступа содержимого Button.
- **Checkbox, верхний отступ содержимого размера `m`.** В сидах `verticalPadding` (переменная `--plasma-checkbox-content-top-offset`) равен 1, в sdds-serv — `0.125rem` (2px) с 2025-02: подпись смещена на 1px. Исправляется на 2.
- **Button, отступ значения размеров `xl`, `l`, `m`.** В сидах `valueMargin` равен 2, в sdds-serv у всех размеров `0 0 0 0.25rem` (4px): значение кнопки прижато к тексту. Исправляется на 4.
- **Switch, прозрачность отключённого состояния.** В сидах инвариант `disableAlpha` равен 1, в sdds-serv `disabledOpacity` — 0.4: отключённый Switch не бледнеет. Исправляется на 0.4.
- Контрольные суммы сидов пересчитываются один раз на пачку (поверх уже лежащей в ветке чистки состояний Switch).
- **Вторая пачка — остальные компоненты сидов** (полный прогон `npm run parity` 2026-12-05 по 59 компонентам и типографике):
  - **Шаблоны `web-adapter.json` для составных значений без шаблона.** Билдер пишет в переменную ядра одно число там, где sdds-serv задаёт два–четыре: `padding: 9px` вместо `0 9px` добавляет вертикальный отступ. Заводятся базовые шаблоны конфигурации `default`: Badge `padding`, `paddingIconOnly` и Chip, Counter `padding` — `0 $1`; EmptyState `padding` — `$1 1rem 1rem 1rem`, `iconMargin` и `descriptionMargin` — `0 0 $1 0`, `buttonMargin` — `$1 0 0 0`; LinkButton `linkButtonPadding` и `linkButtonTextPadding` — `$1 0`, `linkButtonLeftContentMargin` — `0 $1 0 0`, `linkButtonRightContentMargin` и `linkButtonAdditionalContentMargin` — `0 0 0 $1`; Slider `textFieldPadding` — `$1 1rem $1 1rem`. Шаблоны по значению (EmptyState `size` `m`, `s`, `xs`; LinkButton `size=xxs`) строит `web-adapter:variation-templates`.
  - **Литералы сидов с видимой разницей:** IconButton `paddingStart` размеров `xl`, `l`, `m` (20, 16, 12 → 28, 24, 20, как `iconButtonPadding` sdds-serv); Radiobox `size=m` `horizontalPadding` 12 → 10 и `verticalPadding` 1 → 2, `size=s` `toggleBorderWidth` 1 → 2; Steps `size=s` `contentPaddingTop` 6 → 4; Slider инвариант `disabledAlpha` 1 → 0.4 (отключённый Slider не бледнел, как Switch); LinkButton `size=xxs` `linkButtonLeftContentMargin` и `linkButtonRightContentMargin` 1.008 → 4 (в сид попала вертикальная часть значения `0.063rem 0.25rem 0.063rem 0`); Link `underlineBorderWidth` видов `default`, `secondary`, `accent` 0 → 1 (подчёркивание пропадало).
  - **Неверный токен вместо токена sdds-serv:** Breadcrumbs `breadcrumbsStyle` `body.*.bold` → `body.*.normal` (sdds-serv берёт начертание `bodyL` и т. д.: текст был жирным); IconButton `loadingBackgroundColor` видов `default`, `secondary`, `accent` — токен фона вида вместо токена цвета текста (sdds-serv: `var(iconButtonBackgroundColor)`; при загрузке фон кнопки становился цветом текста).
  - Контрольные суммы сидов пересчитываются один раз на вторую пачку.
- Web-плагин превью получает исправление шаблона с новой опубликованной версией генератора; публикация npm, подъём зависимости в plasma и пересборка архива плагина — шаги после влития.

## Capabilities

### New Capabilities

_Нет._

### Modified Capabilities

- `local-web-generation`: добавляются требования к шаблонам отступов содержимого Button и к шаблонам составных отступов Badge, Chip, Counter, EmptyState, LinkButton, Slider в `web-adapter.json` (рядом с требованием «Единственный web-адаптер в CLI»). Исправления значений сидов требований не меняют.

Не правятся (перечислены в итогах задачи): расхождения конфигурации `clear` (DatePicker, Range, TextArea, Autocomplete — плагин берёт шаблоны первой конфигурации с парой, ограничение `web-adapter-variation-templates`), токены темы (скругления Chip, EmbedIconButton, Divider, Slider, Radiobox, состояния `-hover` List, цвета Steps, Link), Radiobox `size=s` `togglePadding` (1px по горизонтали, у размера другая форма значения), цвета подсветки CodeArea (в сидах один литерал на обе темы), Combobox `textFieldChipOpacityReadonly` и RatingInput `valueGap` (в sdds-serv значение перекрывает другая вариация), Table (превью требует LineSkeleton, которого нет в дизайн-системе). Разница типографики Accordion, Calendar, DatePicker, Note, Rating и других — не ошибка сидов: типографика sdds-serv адаптивная, и Storybook шире 960px брал крупную ступень (инструмент теперь сравнивает при узком окне).

## Impact

- `js/cli`: `src/data/web-adapter.json`, тест `src/web-mapping/web-mapping.test.ts`. Первая пачка вышла в опубликованной 0.3.0; вторая едет в неопубликованной 0.3.1 этой ветки (`web-adapter-variation-templates`), отдельный подъём версии не нужен.
- `backend-kt/ds-service`: `component-seeds.json`, контрольные суммы в `backend-kt/app/contracts/resources.sha256.json` и `ComponentSeedsResourceTest`.
- Исправления сидов действуют только на новые дизайн-системы; данные уже созданных на стендах правятся отдельной SQL-командой и только по решению пользователя. Шаблоны в данных дизайн-систем генератор по умолчанию и плагин превью не используют; их отдаёт только временная ручка `POST …/component-config/web-adapter` для генерации с `--web .sdds/web`, у существующих дизайн-систем там осознанно остаётся старый шаблон до удаления ручки.
- plasma `packages/sdds-preview-web-plugin`: после публикации генератора — подъём зависимости и пересборка архива плагина.
