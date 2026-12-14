## Context

- **Общая палитра.** Хранится в таблице `palette` (`type`, `shade`, `saturation`, `value` в HEX), одна на весь стенд. Её читают:
  - значения токенов (`palette_id`, проверка `validPalette` при записи);
  - копия шаблона при создании темы, ссылки палитры темы (`paletteRows`), превью цветов тем;
  - инициализатор значений из сидов и `ensureSeedPaletteRows`;
  - ручка палитры ДС и CRUD каталога;
  - SQL миграции V46;
  - внешние клиенты каталога без параметра: Android Studio plugin (`loadPalette`) и редактор тем `js/apps/client`. Им ответ без параметра нужен прежним.
- **Новая палитра дизайнеров.** Файл `generalOklch.json`: 20 растяжек `general`, 306 ступеней в OKLCH. Сравнение с HEX-палитрой (`general.ts`) показало, что это другая палитра, а не пересчёт:
  - в 71 из 285 общих ступеней разница заметна глазом (ΔE_OK больше 0.02);
  - светлота ступени выровнена между растяжками;
  - ступень 50 не белая;
  - есть `violet` и ступени 125 и 175 у серых растяжек.

  Выводить её из HEX нельзя, её нужно хранить. Все значения файла укладываются в sRGB с точностью до округления.
- **Будущее.** Темы, токены и редактор палитры перейдут на OKLCH позже. Сейчас OKLCH нужен только в пакете, через `dsbuilder palette fetch` и генератор.
- **Источник базового режима.** Его меняет change `add-palette-fetch-generate` (раздел 4в): `palette fetch` в базовом режиме читает каталог `GET …/design-systems/catalog/palette`, а не ручку палитры ДС. Этот change добавляет к каталогу параметр `colorSpace`.

## Goals / Non-Goals

**Goals:**
- Хранить OKLCH-палитру в ds-service так, чтобы ни одно чтение HEX-палитры не изменилось.
- Отдать OKLCH-палитру через каталог по параметру.
- Дать пользователю CLI выбрать пространство базовой палитры флагом на один запуск.

**Non-Goals:**
- Палитра темы, раскрытие ссылок токенов и редактор в OKLCH.
- Пересчёт между HEX и OKLCH на сервере или в CLI.
- Изменение OKLCH-палитры через API. Новая версия палитры дизайнеров приходит новой миграцией.
- Растяжки `additional` в OKLCH: их нет в исходном файле.
- Изменения web-генератора.

## Decisions

### Отдельная таблица `palette_oklch`, а не колонка

```sql
CREATE TABLE palette_oklch (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    type palette_type NOT NULL,
    shade text NOT NULL,
    saturation integer NOT NULL,
    value text NOT NULL CHECK (value LIKE 'oklch(%'),
    position integer NOT NULL,
    created_at timestamp NOT NULL DEFAULT now(),
    updated_at timestamp NOT NULL DEFAULT now(),
    CONSTRAINT palette_oklch_type_shade_saturation_unique UNIQUE (type, shade, saturation)
);
```

Тип `palette_type` (V1) и `timestamp` без зоны — как у `palette`, маппинг Exposed тот же (`postgresEnum`, `timestamp`). `position` — порядок строки в файле дизайнеров (растяжки по тону: red … pink, затем серые; ступени по убыванию): ответ каталога с `oklch` упорядочен по нему, иначе `colors.json` получил бы случайный порядок растяжек.

Рассмотренные варианты:
- **Колонка `color_space` в `palette` с уникальным индексом по четырём полям.** Отвергнута. Каждое из восьми чтений пришлось бы фильтровать по `hex`. Пропущенный фильтр незаметно подмешал бы OKLCH-строки в токены и шаблоны тем. Например, `LEFT JOIN palette ON type, shade` в SQL сидов совпал бы с двумя строками. Кроме того, `palette_id` токена мог бы указать на OKLCH-строку.
- **Колонка `oklch` рядом с `value`.** Отвергнута. В одной строке оказались бы два разных цвета под одним ключом, а у `violet` и ступеней 125 и 175 нет HEX-значения.

Отдельная таблица оставляет все существующие чтения нетронутыми. Когда темы перейдут на OKLCH, решение о хранении пространства в шаблоне и правках тем принимается отдельно, а эта таблица станет его источником.

### Данные — миграция Flyway

Миграция со следующим свободным номером (на `origin/dev` уже есть `V48`–`V51`, поэтому номер выбирается при реализации от свежего `origin/dev`, сейчас `V52`) создаёт таблицу и вставляет 306 строк с `type = 'general'` и значениями из файла как есть. В репозитории нет отдельного источника этой палитры, поэтому данные живут в миграции по правилу «разовые переносы данных — только SQL». Сиды ds-service и `ensureSeedPaletteRows` не меняются. Новая версия палитры дизайнеров — новая миграция с `UPDATE`/`INSERT … ON CONFLICT`.

### Параметр `colorSpace` у каталога

```mermaid
flowchart LR
    CLI["palette fetch<br/>colorSpace"] -->|hex| HEX["GET …/catalog/palette"]
    CLI -->|oklch| OK["GET …/catalog/palette?colorSpace=oklch"]
    HEX --> P[("palette")]
    OK --> PO[("palette_oklch")]
    TOK["токены, темы, ссылки,<br/>CRUD, палитра ДС"] --> P
```

Параметр есть только у списка каталога, через который читает CLI; остальные маршруты палитры (`…/{designSystemId}/palette`, `…/catalog/palette/by-type/{type}`, `…/catalog/palette/{id}`) его не читают и отвечают HEX, это записано в OpenAPI. Ответ — тот же DTO `Palette`, потому что формат строки одинаковый. `id` строки из `palette_oklch` к CRUD каталога не применим: `GET/PATCH/DELETE …/catalog/palette/{id}` ищут только в `palette` и ответят `404`. Это и есть запрет на изменение. Ручка палитры ДС параметр не принимает: она отдаёт ступени, на которые ссылаются токены, а токены ссылаются только на HEX.

Отдельная ручка `/catalog/palette-oklch` отвергнута: при переходе тем на OKLCH понадобилась бы та же развилка, а параметр уже выражает выбор пространства и не множит маршруты.

### CLI: выбор при загрузке, а не при генерации

В `.sdds` лежит одна палитра, поэтому пространство выбирается при загрузке. Генератор собирает то, что скачано. Пространство задаёт только флаг `--color-space` текущего запуска (`palette fetch` и `ds fetch`), без флага — `hex`.

Поле `colorSpace` в `.sdds/config.json` отвергнуто. Конфиг общий для всех платформ проекта: однажды поставленный `oklch` незаметно действовал бы на каждый следующий `ds fetch`, в том числе для Android и iOS, которые OKLCH не поддерживают. Явный флаг виден в команде и не переживает запуск. Тема палитры по-прежнему задаётся `--tenant` или `palette.tenant` (change `add-palette-fetch-generate`).

Значение пространства и сочетание темы и `oklch` проверяются до выбора учётных данных (`resolveThemeRuntime` может обновить OAuth-токен по сети). Сочетание темы и `oklch` — ошибка. Палитра темы существует только в HEX, а молча отдать базовую палитру вместо палитры темы значит выдать неверные цвета.

Старый ds-service проигнорирует неизвестный параметр и вернёт HEX. Поэтому CLI проверяет, что при `oklch` каждое значение начинается с `oklch(`, и иначе отказывает без записи.

`ds fetch` получает флаг `--color-space`, тему палитры берёт из `palette.tenant`. Значение и сочетание с темой он проверяет до загрузки темы, через ту же проверку, что `FetchPaletteUseCase`: ошибка в аргументах не должна оставлять записанными темы и компоненты.

## Программное проектирование

### backend-kt/ds-service, feature-tokens

```kotlin
// domain
enum class PaletteColorSpace(val wireValue: String) {
    HEX("hex"), OKLCH("oklch");
    companion object { fun fromWire(value: String?): PaletteColorSpace? }
}

// application
interface OklchPaletteRepository {
    suspend fun list(): List<PaletteEntry>
}

class ListPaletteUseCase(
    policy: DsAccessPolicy,
    transactions: TransactionRunner,
    repository: PaletteRepository,
    oklchRepository: OklchPaletteRepository,
) {
    suspend fun execute(
        context: DsRequestContext,
        colorSpace: PaletteColorSpace = PaletteColorSpace.HEX,
    ): DsResult<List<PaletteEntry>>
}

// data
internal object PaletteOklchTable : Table("palette_oklch")
class ExposedOklchPaletteRepository : OklchPaletteRepository
```

`PaletteRoutes` разбирает `colorSpace` только в `GET …/catalog/palette`: отсутствие означает `HEX`, неизвестное значение даёт `DsFailure.InvalidRequest("INVALID_COLOR_SPACE")`. Привязка — в `TokensModule`.

### frontend-kt

```kotlin
// feature-theme, domain
enum class PaletteColorSpace(val wireValue: String) { HEX("hex"), OKLCH("oklch") }

// feature-theme, application
data class FetchPaletteCommand(/* … */, val colorSpace: String? = null)
/** Проверка без сети (контекст, `palette.tenant` из конфига, пространство); `ds fetch` вызывает её до загрузки темы. */
class FetchPaletteUseCase { fun validate(command: FetchPaletteCommand): String? }
internal interface RemotePaletteSource {
    suspend fun fetchBasePalette(command: RemoteThemeCommand, colorSpace: PaletteColorSpace): RemoteThemeResult<List<PaletteItem>>
}
data class FetchPaletteResult.Fetched(/* … */, val colorSpace: PaletteColorSpace)
```

`colorSpace` в команде — строка: ошибка неизвестного значения приходит от use case с понятным текстом. `FetchPaletteUseCase` разбирает значение, проверяет сочетание с темой до сети и проверяет ответ.

## Risks / Trade-offs

- [CLI вышел раньше сервера] → проверка префикса `oklch(` и понятная ошибка. Сервер доставляется на стенды первым.
- [OKLCH нужно указывать при каждой загрузке] → плата за то, что выбор не живёт в общем конфиге. Скрипты web-проекта передают `--color-space oklch` явно.
- [Две палитры расходятся по составу: `violet` есть только в OKLCH] → пакет с OKLCH содержит `violet`, с HEX — нет. Это ожидаемо, потребитель выбирает палитру сознательно.
- [Палитра дизайнеров изменится] → новая миграция. Править применённую миграцию нельзя.

### Каталог и анонимное чтение

Каталог `…/catalog/palette` закрыт для анонимного чтения (`OpenApiDocumentResourceTest` это проверяет) и остаётся закрытым. Базовый режим `palette fetch` без входа отказывает понятной ошибкой в любом пространстве (решение change `add-palette-fetch-generate`). Шаг палитры в `ds fetch` без входа базовую палитру пропускает, но только без флага: с явным `--color-space` `ds fetch` передаёт `skipBaseWithoutSignIn = false`, и отказ без входа остаётся ошибкой. Поэтому явный `--color-space hex` и отсутствие флага без входа ведут себя по-разному; справка флага говорит об этом.

## Migration Plan

1. Выкатить ds-service с `V52` на dev, затем на prod. Миграция только добавляет таблицу и не трогает существующие данные.
2. Выпустить `dsbuilder` с `--color-space`.

Откат: прежний CLI не знает `colorSpace` и читает HEX. Таблица `palette_oklch` никому не мешает, удалять её не нужно.
