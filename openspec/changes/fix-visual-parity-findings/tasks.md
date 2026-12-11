## 1. Button: отступ иконки слева

- [x] 1.1 Исправить шаблон `iconMargin → buttonLeftContentMargin` записи `button` в `js/cli/src/data/web-adapter.json` на `0 $1 0 -0.125rem`
- [x] 1.2 Тест в `js/cli/src/web-mapping/web-mapping.test.ts`: для всех конфигураций записи `button` подстановка `0.375rem` в шаблоны `buttonLeftContentMargin` и `buttonRightContentMargin` даёт `0 0.375rem 0 -0.125rem` и `0 -0.125rem 0 0.375rem`; в общем тесте `applyTemplate` заменить пример `0 $1 -0.125rem` на нейтральную строку
- [x] 1.3 Исправить шесть копий шаблона в поправках `adjust` Button в `component-seeds.json`
- [x] 1.4 Путь генератора (`readComponentsMeta` по `js/cli/.sdds/components` со встроенным `web-adapter.json`, подстановка как в `prop.ts`) выдаёт для `iconMargin` `0.375rem` `buttonLeftContentMargin: 0 0.375rem 0 -0.125rem` и `buttonRightContentMargin: 0 -0.125rem 0 0.375rem`; `dsbuilder ds fetch` с локальной `base` не выполнялся — нет входа CLI в локальный стенд, а шаблон генератор по умолчанию берёт не из выгрузки

## 2. Checkbox: верхний отступ содержимого размера `m`

- [x] 2.1 В `component-seeds.json` у Checkbox (`default`, `size=m`) `verticalPadding` 1 → 2, как `contentTopOffset: 0.125rem` в sdds-serv `Checkbox.config.ts`

## 3. Button: отступ значения

- [x] 3.0 В `component-seeds.json` у Button (`default`, `size` = `xl`, `l`, `m`) `valueMargin` 2 → 4, как `buttonValueMargin: 0 0 0 0.25rem` в sdds-serv `Button.config.ts`

## 3a. Switch: прозрачность отключённого состояния

- [x] 3a.1 В `component-seeds.json` у Switch (`default`, инварианты) `disableAlpha` 1 → 0.4, как `disabledOpacity: 0.4` в `disabled` sdds-serv `Switch.config.ts`: отключённый Switch в билдере не бледнел; проверено 2026-12-05 на дизайн-системе `parity2` из новых сидов (`parity-report/seeds-fix2`): `--plasma-switch-disabled-opacity` без расхождений
- [x] 3a.2 Контрольные суммы сидов пересчитаны повторно: `resources.sha256.json` и `ComponentSeedsResourceTest`

## 4. Проверки пачки

- [x] 4.1 Контрольные суммы сидов пересчитаны один раз (поверх чистки состояний Switch): `backend-kt/app/contracts/resources.sha256.json` и `ComponentSeedsResourceTest`
- [x] 4.2 `npm run typecheck && npm test` в `js/cli` проходят
- [x] 4.3 Тесты сидов `feature-components` и `ResourceIntegrityTest` в `backend-kt` проходят
- [x] 4.4 Новая дизайн-система из сидов на локальном стенде: `npm run parity -- --components=Checkbox,Button` не показывает расхождений `--plasma-checkbox-content-top-offset` у размера `m` и `--plasma-button-value-margin` (проверено 2026-12-05 на дизайн-системе `parity`: 0 расхождений обеих переменных и `--plasma-button-left-content-margin`)

## 5. После влития (вне репозитория, в итогах задачи)

- [x] 5.1 [внешняя проверка] Публикация `@sddsjs/design-system-builder-generator` 0.3.0, подъём зависимости в plasma `packages/sdds-preview-web-plugin`, пересборка архива `local-dev/web-preview/preview-web-plugin.zip` по `web-preview-plugin-flow`; повторный прогон `npm run parity -- --components=Button` показывает совпадение `--plasma-button-left-content-margin` (2026-12-04: генератор 0.3.0 опубликован, плагин в plasma на 0.3.0, архив пересобран, `parity-report/button-fix` — 0 расхождений этой переменной)

## 6. Вторая пачка: шаблоны составных отступов

- [x] 6.1 Базовые шаблоны конфигурации `default` в `web-adapter.json`: Badge, Chip, Counter, EmptyState, LinkButton, Slider (значения — в proposal)
- [x] 6.2 Шаблоны по значению — командой `npm run web-adapter:variation-templates -- --plasma=<dir> --write` (EmptyState `size` `m`, `s`, `xs`; LinkButton `size=xxs`); `--check` проходит
- [x] 6.3 Тест в `src/web-mapping/web-mapping.test.ts`: подстановка шаблонов второй пачки даёт форму значения sdds-serv, включая шаблоны по значению EmptyState `xs` и LinkButton `xxs`

## 7. Вторая пачка: сиды

- [x] 7.1 IconButton `paddingStart` `size` `xl`, `l`, `m`: 20, 16, 12 → 28, 24, 20
- [x] 7.2 Radiobox `size=m` `horizontalPadding` 12 → 10, `verticalPadding` 1 → 2; `size=s` `toggleBorderWidth` 1 → 2
- [x] 7.3 Steps `size=s` `contentPaddingTop` 6 → 4
- [x] 7.4 Slider инвариант `disabledAlpha` 1 → 0.4
- [x] 7.5 LinkButton `size=xxs` `linkButtonLeftContentMargin` и `linkButtonRightContentMargin` 1.008 → 4
- [x] 7.6 Link `underlineBorderWidth` видов `default`, `secondary`, `accent` 0 → 1
- [x] 7.7 Breadcrumbs `breadcrumbsStyle` `body.*.bold` → `body.*.normal`; IconButton `loadingBackgroundColor` видов `default`, `secondary`, `accent` — токены фона вида (`surface.default.solid-default`, `surface.default.transparent-secondary`, `surface.default.accent`)
- [x] 7.8 Контрольные суммы сидов пересчитаны: `resources.sha256.json` и `ComponentSeedsResourceTest`

## 8. Проверки второй пачки

- [x] 8.1 `npm run typecheck && npm test` в `js/cli` проходят
- [x] 8.2 Тесты сидов `feature-components` и `ResourceIntegrityTest` в `backend-kt` проходят
- [x] 8.3 Новая дизайн-система из сидов (`parity3`) и плагин с генератором из рабочего дерева: полный прогон `npm run parity` не показывает расхождений переменных из пунктов 6 и 7 в конфигурации `default`; итог прогона и не исправленные находки перечислены в итогах задачи (2026-12-05, `parity-report/all-components-2` и `rerun3`, плагин из `npm pack` 0.3.1 рабочего дерева: у Chip, Counter, EmptyState, Slider, IconButton, Radiobox, Steps, Link, Breadcrumbs — 0 расхождений исправленных переменных в `default`; Badge `paddingIconOnly` и LinkButton `linkButtonTextPadding` — только округление 3.008/3px и 1.008/1px; не исправлено — см. «Не правятся» в proposal)
- [ ] 8.4 [внешняя проверка] После публикации 0.3.1 (пользователь) — подъём зависимости в plasma и пересборка архива плагина (общий шаг с `web-adapter-variation-templates` 5.2, 5.5)
