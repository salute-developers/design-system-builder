## ADDED Requirements

### Requirement: Web-плагин выбирает шаблон по значениям вариаций

Web-плагин SHALL выбирать шаблон многозначного свойства функцией выбора шаблона модуля `web-mapping` пакета генератора. Индекс шаблонов SHALL хранить для каждой пары «свойство + ключ ядра» базовый шаблон и шаблоны по значению из той же конфигурации записи, первой по порядку файла, где пара есть. Для свойств компонента выбранные значения вариаций SHALL браться из `payload.component.variations`; вариация без выбранного значения в него не входит. Для стилей связанных компонентов с `variation` и `name` — в `relatedComponents` и в переменных `compose`-зависимостей — выбранным значением SHALL быть пара этого стиля; для инвариантов и вложенных стилей без `variation` выбор SHALL быть пустым.

#### Scenario: Размер компонента

- **WHEN** payload TextField содержит `component.variations = {size: "xl", labelPlacement: "inner", view: "default"}`, значение `contentLabelInnerPadding` — `literal` `29.008`, а в `web-adapter.json` пакета генератора есть шаблон `size.xl` `$1 0 0.813rem 0`
- **THEN** плагин MUST задать `--plasma-textfield-placement_inner__content-padding: 1.813rem 0 0.813rem 0`

#### Scenario: Значение без шаблона по значению

- **WHEN** payload содержит `component.variations = {size: "m"}`, а шаблона `size.m` нет
- **THEN** плагин MUST подставить значение в базовый шаблон

#### Scenario: Шаблон только во второй конфигурации

- **WHEN** у `tab-item` шаблон `itemPaddingOrientationVertical` есть только в конфигурации `vertical`
- **THEN** плагин MUST применить его так же, как до изменения

#### Scenario: Связанный компонент

- **WHEN** в `styles` есть стиль связанного компонента с `variation: "size"` и `name: "xl"`, а у его записи `web-adapter.json` есть шаблон `size.xl` для свойства этого стиля
- **THEN** плагин MUST подставить значение свойства этого стиля в шаблон `size.xl` и в `relatedComponents`, и в переменных `compose`-зависимости

## MODIFIED Requirements

### Requirement: Web-плагин разрешает payload сам

Web-плагин SHALL переводить payload общего формата в CSS-переменные ядра `@salutejs/plasma-new-hope` сам.

#### Scenario: Дополнительные условия — Web-плагин разрешает payload сам

- **WHEN** сборка формирует web-плагин и его контракт обмена с хостом
- **THEN** Данные `web-adapter.json`, типы API-меты, суффиксы ключей состояний, выбор шаблона по значениям вариаций, подстановку шаблонов, `compose`-связи, перевод px в `rem` и радиус с поправкой, поле типографики, основу имени переменных типографики темы, имя объекта ядра компонента по манифестам генератора, имя переменной цвета темы и суффиксы производных токенов плагин SHALL брать из модуля `web-mapping` пакета генератора и SHALL NOT реализовывать их сам. Выбор параметра состояния по мете остаётся правилом плагина:
  - **ключи токенов ядра** — по API-мете `api-meta.json` своей сборки: каноническое свойство и состояние (`hovered`, `pressed`) → `paramName`;
  - **имена CSS-переменных** — по объектам токенов ядра (`<component>Tokens`, исключения — по `coreTokensExport` манифестов генератора из подкоманды `manifests`);
  - **значения** — из `literal` и из токенов `theme` по `tokenRef`, с переводом единиц протокола в CSS: px в `rem` по базе 16, `#RRGGBBAA` в цвет CSS, слои теней и градиентов в строки CSS, типографику по её полям в параметры ядра;
  - **шаблоны многозначных свойств** — из `web-adapter.json` пакета генератора: свойство → `{ключ ядра: шаблон}`, базовый шаблон из `templates` или шаблон значения вариации из `variationTemplates`, выбранный функцией пакета генератора; `$1…$n` подставляются значениями;
  - **состояния** — из `states` в ключи ядра соответствующего состояния;
  - **переменные темы** окружения (`--text-primary`, `--background-primary` и т. п.) — из цветовых токенов `theme`, фон — из `surface.background`, шрифт — из токена шрифта тела;
  - **переменные типографики темы** (`--plasma-typo-<основа>-<поле>`, основа — по правилу генератора тем: `display` → `dspl`, группа `header` и вес `normal` опускаются) — из типографических токенов `theme`;
  - **производные состояния цвета** — для ключа состояния `hovered`/`pressed` из меты без записи в `states` значение берётся из токена `<tokenId>-hover`/`<tokenId>-active` в `theme`, если он есть.

#### Scenario: Цвет фона кнопки по токену

- **WHEN** payload содержит `component.properties.backgroundColor = {base: {type: "tokenRef", tokenId: "dark.surface.solid.accent"}}`, а в `theme` — этот токен `#2A72F8FF`
- **THEN** плагин MUST задать `--plasma-button-background-color` со значением этого цвета

#### Scenario: Состояние нажатия

- **WHEN** у `backgroundColor` есть запись `states` с `when: ["pressed"]`
- **THEN** плагин MUST задать CSS-переменную ключа ядра, который мета сопоставляет `backgroundColor` и `pressed`

#### Scenario: Размер

- **WHEN** свойство `height` ссылается на токен `dimension` со значением `48`
- **THEN** плагин MUST задать CSS-переменную высоты со значением `3rem`

#### Scenario: Bold у текста

- **WHEN** у `Text` свойство `typoFontWeightBold` — `literal` `var(--plasma-typo-text-m-bold-font-weight)`, а в `theme` есть токен `text.m.bold` с весом 600
- **THEN** плагин MUST задать `--plasma-typo-text-m-bold-font-weight: 600`, и «Text Bold» MUST рисоваться с этим весом

#### Scenario: Наведение без значения состояния

- **WHEN** у `Button.backgroundColor` источник `tokenRef` `dark.surface.default.accent`, в `states` нет `hovered`, а в `theme` есть `dark.surface.default.accent-hover`
- **THEN** плагин MUST задать CSS-переменную ключа наведения из меты значением `dark.surface.default.accent-hover`

#### Scenario: Свойство без параметра в мете

- **WHEN** payload содержит свойство, которого нет в мете для этого компонента
- **THEN** плагин MUST отрисовать компонент без этого свойства и вернуть предупреждение в `success`

#### Scenario: Типографика заголовка

- **WHEN** в `theme` есть типографический токен `header.h3.bold`, а значение свойства Calendar — `var(--plasma-typo-h3-bold-font-weight)`
- **THEN** плагин MUST объявить `--plasma-typo-h3-bold-font-weight`, и значение MUST разрешиться

#### Scenario: В плагине нет копий общих данных и правил

- **WHEN** проверяется исходный код `packages/sdds-preview-web-plugin` репозитория plasma
- **THEN** в нём MUST NOT быть файла `web-adapter.json`, закоммиченного `api-meta.json` и собственных реализаций выбора шаблона по значениям вариаций, подстановки шаблонов, перевода px в `rem`, выбора поля типографики, имён переменных цвета и типографики темы, таблиц объектов ядра по компонентам
- **THEN** эти функции MUST импортироваться из `@sddsjs/design-system-builder-generator/web-mapping`
