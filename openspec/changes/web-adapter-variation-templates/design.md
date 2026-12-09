## Контекст

Свойство билдера переводится в web-параметр ядра через шаблон `web-adapter.json`: значение свойства подставляется в `$1`, прочие части составного значения записаны константой. Шаблон хранится по конфигурации компонента (`styles.<конфигурация>.templates`), а не по значению вариации, поэтому константа одна на все размеры. `import:plasma` снимает её с опорного размера (значение по умолчанию, обычно `m`), а об отличиях на других размерах только предупреждает (`approx`, «шаблон один на свойство»). На остальных значениях вариации результат расходится с sdds-serv.

Сверка шаблонов с конфигами `packages/sdds-serv/src/components/<X>/<X>.config.ts` нашла 111 шаблонов в 18 компонентах (Autocomplete, Combobox, DatePicker, DateTimePicker, Dropdown, InformationWrapper, Note, NumberInput, Pagination, Range, Select, Table, TextArea, TextField, TextFieldGroup, TextFieldSlider, TimePicker, Toast). Отчёт `npm run parity` подтверждает расхождения у TextField и Select.

Поправки `adjust` в сидах ds-service генератор и плагин не читают: шаблоны живут только в `web-adapter.json`.

```mermaid
flowchart LR
  S[конфиги sdds-serv] -->|разбор import:plasma| L[cli/local: заполнение и проверка]
  L --> A[web-adapter.json<br/>templates + variationTemplates]
  A --> M[web-mapping<br/>выбор шаблона пары]
  M --> G[генератор<br/>вариация и значение стиля]
  M --> P[web-плагин превью<br/>payload.component.variations]
```

## Цели / Вне целей

**Цели:**
- Задавать шаблон web-параметра для отдельного значения вариации; без него действует базовый.
- Одно правило выбора для генератора и плагина — функции модуля `web-mapping`.
- Строить шаблоны по значению тем же разбором конфигов sdds-serv, что и базовые, одной локальной командой с режимами записи и проверки — для новых и существующих записей.

**Вне целей:**
- Редактирование констант шаблона в билдере (нужна модель с несколькими свойствами на один параметр ядра; отдельная задача).
- Отдельные шаблоны конфигураций `clear` и других без своей записи в `styles` адаптера: они получают шаблоны той конфигурации, откуда генератор берёт базовый (сейчас `default`), как и сегодня. Шаблоны конфигураций строит и выбирает изменение `parity-followups`.
- Шаблоны в базе `ds-service`, ручка `POST …/component-config/web-adapter`, поправки `adjust` в сидах, значения сидов.
- Разница в подставляемой части `$1` (значение сида против округлённого rem sdds-serv, например `9` → `0.5625rem` против `0.563rem`) — вопрос сидов.

## Решения

### Формат: поле `variationTemplates` рядом с `templates`

```json
"styles": {
  "default": {
    "templates": { "contentLabelInnerPadding": { "contentLabelInnerPadding": "$1 0 0.375rem 0" } },
    "variationTemplates": {
      "size": {
        "xl": { "contentLabelInnerPadding": { "contentLabelInnerPadding": "$1 0 0.813rem 0" } }
      }
    }
  }
}
```

Ключи — имена вариаций ядра и их значений. В генераторе это `binding.name` и имя стиля выгрузки (`toConfig`), в клиенте — `variation.getName()` → `style.getName()` (`composePreview/draft.ts`), они попадают в `payload.component.variations`. Вариация без выбранного стиля в payload не передаётся — тогда действует базовый шаблон.

Альтернативы:
- значение шаблона — строка или объект по значениям. Ломает тип `StyleTemplates` опубликованного плагина; отклонено.
- шаблоны в манифесте генератора или в сидах. Противоречит правилу «шаблоны только в `web-adapter.json`»; отклонено.

Плагин на прежней версии генератора поле не читает и работает по базовым шаблонам, как сейчас. Генератор с `--web` читает адаптер выгрузки ds-service без `variationTemplates` — тоже только базовые шаблоны.

### Правило выбора и функции web-mapping

Выбор делается над данными одной пары «свойство + ключ ядра»:
1. шаблон `byVariation[вариация][значение]` для вариации из выбранных значений, у которой он есть (неоднозначность запрещена тестом данных: шаблоны пары — не больше чем в одной вариации конфигурации);
2. иначе базовый шаблон;
3. иначе шаблона нет — значение пишется как есть.

Генератор знает пару не через запись адаптера, а через API компонента (`WebToken`), поэтому общая функция работает с готовыми данными пары, а извлечение из записи адаптера — отдельный помощник.

**Генератор.** Выбор передаётся в месте вывода конфига (`generator/creators/createComponentConfig.ts`: вариации, пересечения, инварианты), где имена вариации и стиля уже известны: стиль вариации — одна пара, пересечение — его члены (флаг → `"true"`), инварианты — пусто. Так не нужно пробрасывать выбор через конструкторы `Style`/`Props`/`Prop` и пути редактирования. `TypographyProp` шаблонов не применяет и не меняется.

**Плагин.** Индекс хранит для каждой пары базовый шаблон и шаблоны по значению из первой по порядку файла конфигурации, где пара есть, — как сейчас ищется базовый шаблон по паре (у `tab-item` шаблон `itemPaddingOrientationVertical` есть только в `vertical`). Выбор: для свойств компонента — `payload.component.variations`; для стилей связанных компонентов с `variation`/`name` — пара стиля, в обоих местах `related.ts` (`resolveRelatedComponents` и `resolveComposeVariables`, где записи стилей сейчас сливаются в один вызов); для инвариантов и вложенных стилей — пусто.

### Ограничение плагина: значения приходят сведёнными

Payload передаёт свойства компонента уже сведёнными из выбранных стилей, без признака источника, поэтому плагин выбирает шаблон по выбранным значениям, а генератор — по стилю, где задано значение. Они совпадают, если свойство с шаблоном по значению задаётся только в стилях этой вариации. Поэтому шаблоны по значению не заводятся для свойств, которые в сидах базовой ДС задаются ещё где-то (в другой вариации или инвариантах). Известный случай — Toast `closeIconMargin` и `contentLeftMargin` (`size.m` и `shape.pilled`). Команда сверки перечисляет такие свойства; для них остаётся базовый шаблон, как сейчас.

### Построение данных

Разбор конфига в `import:plasma` уже получает значения параметра по стилям вариации и позиции `$`. Он выносится в функцию, которая кроме базового шаблона возвращает шаблоны по значению для стилей конфигурации `default`, у которых части вне `$` отличаются от базового. Для существующих записей позиции `$` задаёт записанный базовый шаблон (часть правлена руками: Select `buttonPadding` `$1 0 $1`, TextField `contentRightWrapperMargin` `$1 $1 $1 0`); несовпадение с разбором и разные значения на позициях `$` — предупреждение «разная форма». Отличия других конфигураций — предупреждение. `import:plasma` выводит запись адаптера с базовыми шаблонами и предупреждением `approx`; шаблоны по значению после переноса записи в `web-adapter.json` строит локальная команда: правило одно, а не два.

Новая локальная команда `js/cli` (`cli/local`, не публикуется) проходит записи `web-adapter.json`, для которых есть конфиг sdds-serv в клоне plasma:
- режим записи заполняет `variationTemplates` записи `default`;
- режим проверки завершается ошибкой при расхождении;
- пропускает свойства из предыдущего раздела, читая все конфигурации компонента в `backend-kt/ds-service/.../component-seeds.json` по тому же пути, что `seeds:update`;
- ключи берёт по именам sdds-serv; значение, которого нет среди стилей сидов (Toast `pilled: true` против `shape.pilled`), пропускает с сообщением;
- ошибкой в режиме проверки считает только расхождение констант у строящихся шаблонов, остальное — предупреждения; без пути к клону plasma падает; печатает коммит клона;
- перечисляет пропущенные свойства и разную форму значения; конфигурации (`clear`) разбирает изменение `parity-followups`.



### Программное проектирование

```ts
// js/cli/src/web-mapping/web-adapter.ts
export type StyleTemplates = Record<string, Record<string, string>>;
export type VariationTemplates = Record<string, Record<string, StyleTemplates>>;
export interface WebAdapterStyle { templates?: StyleTemplates; variationTemplates?: VariationTemplates }
export interface WebAdapterEntry { /* … */ styles?: Record<string, WebAdapterStyle> }

/** Шаблоны пары: вариация → значение → шаблон. */
export type TemplatesByVariation = Record<string, Record<string, string>>;

export function selectTemplate(
  base: string | undefined,
  byVariation: TemplatesByVariation | undefined,
  selection: Readonly<Record<string, string>>,
): string | undefined;

export function pairTemplates(
  style: WebAdapterStyle | undefined,
  property: string,
  param: string,
): { base?: string; byVariation?: TemplatesByVariation };
```

```ts
// js/cli/src/generator/componentBuilder/type.ts
export interface WebToken { name: string; adjustment: string | null; variationAdjustments?: TemplatesByVariation }
// Prop: createWebToken(value, selection?) / getWebTokenValue(..., selection?) — выбор только из места вывода
```

```ts
// plasma packages/sdds-preview-web-plugin/src/resolve/templates.ts
export type TemplateIndex = Map<string, Map<string, { base?: string; byVariation?: TemplatesByVariation }>>;
export const templateFor: (index, component, property, param, selection) => string | undefined;
```

## Риски / Компромиссы

- [Свойство с шаблоном по значению задано ещё в другой вариации или инвариантах] → плагин и генератор выберут разные шаблоны. Такие свойства исключаются при построении данных и перечисляются командой; при изменении сидов команда проверки это покажет.
- [ДС переименовала значения вариаций] → шаблоны по значению не найдутся, действует базовый — как до изменения.
- [Опубликованный плагин на старом генераторе] → видит только базовые шаблоны; исправление доходит до превью после публикации генератора и подъёма зависимости в plasma.
- [Поправки `adjust` в сидах хранят прежние шаблоны] → их читают запись адаптера из базы (`POST …/component-config/web-adapter`, в том числе как публичное чтение), пакет редактора в режиме `web` и `--web` генератора; расхождение данных базы и `web-adapter.json` сохраняется до удаления этих путей.
- [Клон plasma ушёл от ядра сидов] → команда печатает коммит клона; сверка выполняется на коммите, совместимом с ядром `0.393.0-dev.0`, он фиксируется в итогах задачи.
- [Ошибка разбора] → режим проверки команды и `npm run parity` для TextField и Select по частям вне `$`.

## План миграции

1. `js/cli`: функции `web-mapping`, генератор, разбор в `import:plasma`, локальная команда, данные `web-adapter.json`, тесты. Версия пакета: 0.3.0 уже опубликована, поэтому подъём до 0.3.1.
2. Ручная публикация пакета генератора в npm (пользователь).
3. plasma `packages/sdds-preview-web-plugin` по `.agents/skills/web-preview-plugin-flow/SKILL.md`: подъём зависимости (lock из корня plasma), правки и тесты, `npm run lint` и `npm run build`, коммит в plasma до `npm run package`, архив в `local-dev/web-preview`, блок `web-provenance` в `local-dev/README.md`, публикация на локальный стенд.
4. `npm run parity` по TextField и Select на дизайн-системе из текущих сидов.

Откат — прежняя версия генератора в плагине; `variationTemplates` старые потребители игнорируют.
