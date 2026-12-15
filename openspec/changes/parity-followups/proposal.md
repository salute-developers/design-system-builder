## Why

После второй пачки исправлений сравнение со Storybook sdds-serv оставило расхождения, которые нельзя закрыть правкой одного значения:

- Пакет дизайн-системы отдаёт `Skeleton` вместо набора sdds-serv `LineSkeleton`, `TextSkeleton`, `RectSkeleton`, `withSkeleton`. Из-за этого превью Table не открывается: оно ищет в дизайн-системе компонент `LineSkeleton`.
- У конфигураций, кроме `default` (`clear` у Range, DatePicker, TextArea, Autocomplete и других, `transparent` у Badge), в sdds-serv другая форма составных значений. Генератор и web-плагин превью берут шаблоны первой конфигурации, поэтому `clear` расходится и в пакете, и в превью.
- Combobox: свойства чипа (`textFieldChipOpacityReadonly`, цвета и фоны чипа) отличаются от sdds-serv при `chipView` `default` и `accent`. RatingInput `valueGap` отличается на крупных размерах. Причина в данных сидов.
- Инструмент сравнения не сравнивает выпадающие и всплывающие слои отдельно: у Dropdown, Combobox и Tooltip слой либо не попадает в снимок, либо смешивается с полем.

## What Changes

- **BREAKING** Компонент `Skeleton` в сгенерированном пакете экспортирует `LineSkeleton`, `TextSkeleton`, `RectSkeleton` и `withSkeleton`, как sdds-serv; экспорта `Skeleton` больше нет. Обёртка пишется из шаблона генератора, манифест получает поле с именами экспортов обёртки. Версия генератора `@sddsjs/design-system-builder-generator` поднимается до `0.4.0` (неопубликованная `0.3.1` в этой ветке заменяется).
- Story Table в web-плагине превью берёт связанный компонент `Skeleton` дизайн-системы (клиент считает обязательными и необязательные связанные компоненты story, поэтому отсутствие `LineSkeleton` закрывало превью). Story Skeleton собираются как в sdds-serv: `LineSkeleton`, `TextSkeleton = textSkeleton(LineSkeleton)`, `RectSkeleton`.
- Шаблоны web-параметров задаются по конфигурациям: `web-adapter.json` получает записи `styles.<конфигурация>` для конфигураций, у которых форма значения отличается от `default`. Локальная команда шаблонов строит и проверяет их по конфигам sdds-serv `<X>.<конфигурация>.config.ts`. Генератор берёт шаблоны конфигурации, для которой пишет конфиг темы; без своих — шаблоны `default`, а у компонентов без конфигурации `default` (Tabs, TabItem, IconTabItem) — первой записи `styles`, как сейчас.
- Payload превью получает необязательное поле `component.configuration` — имя конфигурации. Клиент передаёт его в payload `WEB`, web-плагин выбирает по нему шаблоны; payload `COMPOSE` поле пока не получает. Схема Preview Protocol меняется без повышения версии. Копия схемы в plasma-android уже отстала от канонической, и её Kotlin-модель не знает прежних правок схемы: синхронизация копии — отдельная задача в plasma-android.
- Сиды Combobox: 12 свойств чипа, которые задают и `view`, и `chipView`, убираются из `view` (в sdds-serv `chipView` применяется после `view` и всегда перекрывает его, а у нас `view` применяется последней). Сиды RatingInput получают 22 сочетания `size` × `iconSize` для `valueGap` и `valueGapWithLimitLabels` из `intersections` sdds-serv.
- Инструмент сравнения сравнивает выпадающие и всплывающие слои отдельно от поля: снимок, переменные ядра и стили. Первая партия — Dropdown и Combobox (`alwaysOpened`) и Tooltip (открыт в обеих историях); у остальных слой в историях не открывается аргументом.
- Не входит: цвета подсветки CodeArea. В sdds-serv это токены темы `syntax-*`, а в справочнике токенов DS Builder такой группы нет; её добавление затрагивает ds-service, клиент и генератор темы и выносится в отдельное изменение.

## Capabilities

### New Capabilities

Нет.

### Modified Capabilities

- `generator-component-manifest`: имена экспортов шаблонной обёртки задаются манифестом; Skeleton экспортируется как в sdds-serv.
- `local-web-generation`: шаблоны web-параметров по конфигурациям; построение и проверка шаблонов конфигураций по sdds-serv.
- `preview-payload-contract`: необязательное имя конфигурации в `component`.
- `web-preview-plugin`: выбор шаблонов по конфигурации payload; Skeleton и связанный компонент Table.
- `component-visual-parity-report`: сравнение выпадающих и всплывающих слоёв.

## Impact

- `js/cli`: генератор (`templates/Skeleton`, манифест, `createComponentIndex`, выбор шаблонов по конфигурации в `component-source.ts`), `web-mapping`, `src/data/web-adapter.json`, локальная команда `web-adapter:variation-templates`, тесты; версия `0.4.0`.
- `js/apps/client`: сборка payload превью (`composePreview`), инструмент сравнения `tests/parity`.
- `backend-kt/preview/contract`: схема Preview Protocol и её отпечаток. `backend-kt/ds-service`: `component-seeds.json` и контрольная сумма сидов. `frontend-kt` не затрагивается: Kotlin-ассемблер payload `COMPOSE` и общий эталон `assembler-golden.json` не меняются.
- plasma `packages/sdds-preview-web-plugin`: шаблоны по конфигурации, story Skeleton и Table, зависимость генератора `0.4.0`; архив плагина в `local-dev/web-preview`.
- plasma-android в этом изменении не правится: синхронизация копии схемы ждёт правки Kotlin-модели под прежние изменения схемы.
- Пользователи пакетов дизайн-систем, импортирующие `Skeleton`, переходят на `LineSkeleton`.
- Правки сидов действуют на новые дизайн-системы; данные стендов правятся отдельной SQL-командой по решению пользователя.
