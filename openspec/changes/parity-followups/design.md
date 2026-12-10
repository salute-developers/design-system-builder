## Context

Отчёт сравнения со Storybook sdds-serv после изменения `fix-visual-parity-findings` оставил расхождения, которые не закрываются одним значением сида:

- Шаблон генератора для `Skeleton` отдаёт `Skeleton`, `RectSkeleton`, `withSkeleton`; sdds-serv — `LineSkeleton`, `TextSkeleton`, `RectSkeleton`, `withSkeleton` (`packages/sdds-serv/src/components/Skeleton/Skeleton.ts`). Story Table плагина перечисляет связанный компонент `LineSkeleton`, которого в дизайн-системе нет: компонент называется `Skeleton`. Клиент считает обязательными и необязательные связанные компоненты story (`ComponentEditorPreview.tsx`), поэтому превью Table закрыто сообщением «Превью недоступно», хотя у story есть запасной компонент ядра.
- `web-adapter.json` хранит шаблоны конфигурации `default`; записи других конфигураций есть только у TabItem и IconTabItem (`horizontal`, `vertical`), у которых конфигурации `default` нет. Генератор (`toApi` в `component-source.ts`) берёт шаблон первой конфигурации, где он есть, потому что API в модели генератора один на компонент; плагин (`indexTemplates`) делает то же, потому что не знает конфигурацию payload. У `clear` в sdds-serv другая форма составных значений: отступы индикатора, поля и подсказки задаются в других позициях (`auto 0 -0.5rem auto` у `default` и `2.563rem -1.25rem auto auto` у `clear`). Конфигурации есть у Autocomplete, Badge, CodeArea, DatePicker, DateTimePicker, Range, Select, TextArea, TextField, TextFieldSlider.
- Combobox: 12 свойств чипа (`textFieldChipOpacityReadonly`, `textFieldChipColor*`, `textFieldChipBackground*`, `textFieldChipCloseIconColor*`) заданы и в `view`, и в `chipView`. В sdds-serv `chipView` применяется после `view` и всегда перекрывает его. В билдере вариация с ролью цветовой схемы (`view`) применяется последней, поэтому действуют значения `view`: прозрачность 0.72 и цвета стиля `chipView=secondary` при любом `chipView`.
- RatingInput: `valueGap` и `valueGapWithLimitLabels` sdds-serv задаёт ещё в 22 `intersections` (`size` `h1`…`dsplS` × `iconSize`, у `h4` и `h5` без `s`), а `import:plasma` пересечения пропускает. Сочетания вариаций модель хранит (`combinations` в сидах TextField, Select, Combobox, Autocomplete).
- Инструмент сравнения ищет корень только в области истории и снимает его область. Слой Tooltip рисуется в портале и в снимок не попадает; списки Dropdown и Combobox без портала рисуются внутри корня и смешиваются со сравнением поля.

## Goals / Non-Goals

**Goals:**

- Пакет дизайн-системы экспортирует Skeleton как sdds-serv; превью Table открывается.
- Шаблоны составных значений выбираются по конфигурации в генераторе и в превью одним правилом из `web-mapping`.
- Combobox и RatingInput совпадают с sdds-serv на новых дизайн-системах.
- Слои Dropdown, Combobox и Tooltip сравниваются отдельно от поля.

**Non-Goals:**

- Цвета подсветки CodeArea: нужна новая группа цветовых токенов `syntax` (справочник токенов, разделы групп в ds-service, клиент, генератор темы, платформы) — отдельное изменение.
- Перенос `intersections` в `import:plasma` и правило перекрытия вариаций в импортёре: сиды правятся данными, импортёр сообщает о пропуске, как раньше.
- Переименование компонента `Skeleton` дизайн-системы и правка данных стендов.
- Передача пропа `appearance` компоненту в превью: превью рисует конфигурацию её значениями, находка `appearance-not-passed` остаётся пояснением.

## Decisions

### Skeleton через шаблонную обёртку

Обёртка `templates/Skeleton/Skeleton.ts` повторяет sdds-serv и импортирует конфиг темы `./Skeleton.config`, который генератор пишет из данных. Механизм шаблонных обёрток уже есть (Toast). Чтобы `index.ts` не экспортировал несуществующий `Skeleton`, манифест получает поле `exports` — имена экспортов обёртки вместо имени компонента. `RectSkeleton` и `withSkeleton` реэкспортирует сам шаблон, как `Skeleton.ts` sdds-serv, поэтому в `exports` все четыре имени. Шаблон импортирует `./Skeleton.config`, который генератор пишет только у непустого компонента с одной конфигурацией `default`: в остальных случаях генерация останавливается с понятной ошибкой. Дочерним компонентам `compose` поле `exports` не поддержано: их шаблонную обёртку генератор в папку родителя не копирует.

Файл конфига остаётся `Skeleton.config.ts`, а не `LineSkeleton.config.ts` как в sdds-serv: он внутренний, а другое имя потребовало бы ещё одного поля манифеста.

Альтернатива — переименовать компонент дизайн-системы в `LineSkeleton` — отклонена: компонент есть в дизайн-системах стендов, и сиды разошлись бы с ними; `Skeleton` описывает настройки всего семейства.

Поле `exports` заменяет в строке реэкспорта обёртки только имя `<X>`; `reexports.local` дописываются к нему, как сейчас. 

Удаление экспорта `Skeleton` несовместимо, поэтому генератор поднимается до `0.4.0` (неопубликованная `0.3.1` ветки заменяется, отдельной публикации `0.3.1` не будет).

Шаблонная обёртка не получает правил рантайм-пропсов из API-меты. Если у Skeleton они есть, генератор предупреждает, и правила переносятся в шаблон вручную.

### Шаблоны по конфигурациям

```mermaid
flowchart LR
    SS["sdds-serv &lt;X&gt;.&lt;конфигурация&gt;.config.ts"] --> CMD["web-adapter:variation-templates --write"]
    SEED["component-seeds.json"] --> CMD
    CMD --> WA["web-adapter.json styles.&lt;конфигурация&gt;"]
    WA --> WM["web-mapping: шаблоны пары для конфигурации"]
    WM --> GEN["генератор: конфиг темы конфигурации"]
    WM --> PL["плагин: payload.component.configuration"]
```

- `web-adapter.json` хранит записи `styles.<конфигурация>` только с отличающимися от `default` парами; отсутствие пары означает шаблон `default`. Так запись остаётся короткой, а конфигурации без отличий не дублируют `default`.
- `web-mapping` получает функцию шаблонов пары для конфигурации: запись конфигурации, затем `default`, затем первая запись с шаблоном пары. Последний шаг сохраняет поведение компонентов без `default` (Tabs, TabItem, IconTabItem) и связанных стилей в payload, которые приходят без имени конфигурации. Функцию вызывают генератор и плагин; собственные правила выбора записи из обоих убираются.
- Генератор: шаблоны в API компонента хранятся по конфигурациям (`WebToken.configurationAdjustments`). `Config` знает свою конфигурацию (`configID` равен имени стиля адаптера), и имя конфигурации передаётся через вариации, стили, свойства и сочетания до `Prop`, который подставляет значение в шаблон.
- Плагин узнаёт конфигурацию из нового необязательного поля payload `component.configuration`; разбор payload и тип `PreviewPayload` плагина получают это поле. Альтернатива — передавать шаблоны в payload — противоречит правилу контракта: знание библиотеки платформы в payload не передаётся. Имя конфигурации — понятие модели билдера, общее для платформ, поэтому поле допустимо. Клиент передаёт его только в payload `WEB`: иначе пришлось бы менять Kotlin-ассемблер `COMPOSE` в `frontend-kt` и общий эталон `assembler-golden.json` ради поля, которое Compose-плагину не нужно.
- Команда шаблонов строит записи конфигураций по конфигам sdds-serv. Позиция `$1` у конфигурации определяется совпадением части значения sdds-serv со значением в сидах этой конфигурации, потому что у `clear` подставляемая часть стоит в другой позиции, чем у `default`. У `clear` константы тоже меняются по размеру (`-1.25rem`, `-1.125rem`), поэтому запись конфигурации получает базовый шаблон по самой частой форме и шаблоны по значению для остальных. Неоднозначные случаи пропускаются с предупреждением, а не угадываются.

Требование изменения `web-adapter-variation-templates` о том, что отличия `clear` команда только перечисляет, этим изменением заменяется: текст того изменения правится, архивируется оно раньше этого.

### Сиды Combobox и RatingInput

Combobox: 12 свойств чипа, которые задают и `view`, и `chipView`, удаляются из стилей `view` и из привязок к `view`. Каждый стиль `chipView` задаёт их все, поэтому в sdds-serv значения `view` до экрана не доходят. Свойства `*Active`, которых в `chipView` нет, остаются в `view`. Порядок вариаций в билдере не меняется: `view` закреплена последней.

RatingInput: в конфигурацию `default` добавляются 22 сочетания `size` × `iconSize` (44 значения) для `valueGap` и `valueGapWithLimitLabels` со значениями `intersections` sdds-serv в px.

Повторный `seeds:update` этих компонентов вернул бы расхождение, поэтому в проверке сидов оба случая закрепляются тестом.

### Слои в инструменте сравнения

Конфигурация компонента получает `overlay`: обязательный селектор корня слоя и, при необходимости, закреплённые аргументы открытия. Поиск по префиксу переменных ядра для слоя не годится: префикс у слоя и поля общий, и первым нашёлся бы корень поля. Корень слоя ищется во всём документе стороны (iframe Storybook, iframe плагина) и помечается своим атрибутом `data-parity-overlay`, чтобы не сбросить метку корня поля. Слой снимается и сравнивается теми же функциями, что корень, отдельным блоком результата точки; снимок ограничен видимой областью стороны, выход за неё помечается.

Первая партия — компоненты, у которых слой открыт в обеих историях: Dropdown и Combobox (`alwaysOpened` в обеих историях), Tooltip (открыт в обеих историях). У Select и Autocomplete пропа открытия нет; DatePicker, TimePicker и Popover в историях плагина открываются внутренним состоянием. Для них нужен аргумент открытия в истории плагина — отдельная задача, они перечисляются в итогах.

## Программное проектирование

```ts
// js/cli/src/generator/types/index.ts
interface ComponentManifest {
    /** Имена экспортов шаблонной обёртки вместо имени компонента. */
    exports?: string[];
}

// js/cli/src/web-mapping/web-adapter.ts
/** Шаблоны пары конфигурации: запись конфигурации, для пары без шаблона — `default`. */
export const configurationPairTemplates: (
    entry: WebAdapterEntry | undefined,
    configuration: string | undefined,
    property: string,
    param: string,
) => { base?: string; byVariation?: TemplatesByVariation };

// js/cli/src/generator/componentBuilder/type.ts
interface WebToken {
    adjustment: string | null;
    variationAdjustments?: TemplatesByVariation;
    /** Шаблоны конфигураций, отличные от `default`: имя конфигурации → шаблоны. */
    configurationAdjustments?: Record<string, { adjustment: string | null; variationAdjustments?: TemplatesByVariation }>;
}

// backend-kt/preview/contract/schemas/v1/preview-payload.schema.json
// component: { id, configuration?: string, variations?, properties? }

// js/apps/client/tests/parity/components.ts
interface ComponentConfig {
    overlay?: { selector: string; args?: Readonly<PointArgs> };
}
```

## Миграция и совместимость

- Пакеты дизайн-систем, сгенерированные генератором `0.4.0`, не экспортируют `Skeleton`; потребители переходят на `LineSkeleton`. Это указывается в описании релиза генератора.
- Схема Preview Protocol меняется без повышения версии, как предусматривает контракт. Канонический файл и его отпечаток `CONTRACT.sha256` обновляются вместе; копия в plasma-android уже отстала от канонической (нет `defaults`, WOFF/WOFF2, `family`, `fontStyle`, полей `styles[]` и фикстуры `related-styles-woff2.json`). Синхронизация `fingerprint.sh --sync-to` проверена и откатана: Kotlin-модель plasma-android не знает этих прежних правок, и её тест контракта падает на `WOFF2`. Догнать модель — отдельная задача в plasma-android; Android-хост поле `configuration` не передаёт, поэтому отставание копии превью Android не ломает.
- Сиды действуют на новые дизайн-системы; данные стендов правятся SQL-командой только по решению пользователя.
- Плагин в plasma переходит на генератор `0.4.0` после его публикации пользователем; до этого архив плагина в `local-dev` собирается на локальном пакете и помечается «не публиковать».

## Risks / Trade-offs

- [Позиция `$1` у конфигурации не находится однозначно, например, две части равны значению сида] → пара пропускается с предупреждением, `--check` фиксирует набор пропусков в выводе.
- [Шаблон по конфигурации есть в адаптере, а хост старой версии не передаёт `configuration`] → плагин берёт `default`, как сейчас; регресса нет.
- [Удаление `view.textFieldChipOpacityReadonly` меняет поведение, если в дизайн-системе изменят `chipView`] → это и есть поведение sdds-serv: значение задаёт `chipView`.
- [Слои рисуются с анимацией появления] → снимок слоя делается после окончания отрисовки и с отключёнными анимациями, как для корня.

## План проверки и развёртывания

- `js/cli`: `npm run typecheck && npm test`, `web-adapter:variation-templates --check` с клоном plasma, генерация и сборка пакета с компонентом Skeleton.
- `js/apps/client`: тесты сборки payload и схемы, `npm run build`, юнит-тесты инструмента сравнения.
- `backend-kt`: тесты `:ds-service:feature-components` и проверка целостности ресурсов; тест контракта превью.
- plasma: lint, сборка и тесты плагина на локальном пакете генератора; архив в `local-dev`.
- plasma-android: тест контракта схемы.
- Сравнение на новой дизайн-системе: Skeleton, Table, Tabs, Range, DatePicker, DateTimePicker, TextArea, Autocomplete, Select, TextField, TextFieldSlider, Badge, Combobox, RatingInput, Dropdown, Tooltip.
