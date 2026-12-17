## Контекст

- `theme fetch` уже читает базовую палитру (`GET …/design-systems/{designSystemId}/palette`, строки `{ type, shade, saturation, value }`) и пишет её в `.sdds/tenants/palette.json`. Файл плоский (`{ shade: { step: hex } }`), без правок тем. Генераторы Android, iOS и web используют его только для раскрытия ссылок `[type.shade.step]` в значениях токенов. ds-service сам раскрывает ссылки по палитре темы, поэтому файл стал запасным путём.
- Палитра темы (`GET …/tenants/{tenantId}/palette`, `ThemePalette`) состоит из групп. В группе есть только растяжки, на которые ссылаются её токены или которые в ней изменены. Остальные ссылки токенов группы раскрываются по копии шаблона темы (`template`).
- Web-генератор собирает пакет из частей `theme` и `components`. Сборка rollup с `preserveModules` раскладывает исходники `src/<часть>` в одноимённые каталоги пакета, а `files` в `package.json` перечисляет их явно.
- `ProjectConfig` в `core-workspace` — типизированная модель со строгим кодеком (`ignoreUnknownKeys = false` в `ProjectConfigCodec`). Неизвестное поле не теряется, а ломает чтение конфига, поэтому поле `palette` добавляется в модель, а прежние версии `dsbuilder` конфиг с ним не прочитают.
- Пакет собирает rollup из `src-css/index.ts`, а не из `src/index.ts`. Этот индекс и копии исходников готовит `scripts/copy-linaria-components.sh`, сейчас только для темы и компонентов.

## Цели / Вне целей

**Цели:**
- Загружать палитру базы или выбранной темы в `.sdds/palette/colors.json` в форме, удобной для потребителя.
- Генерировать из этого файла экспорт `palette` в web-пакете и подключить шаги к `ds fetch` и `ds generate`.

**Вне целей:**
- Изменения ds-service и его API.
- Генерация палитры для Android и iOS: делегаты отвечают «не поддерживается», пока у инструментов нет такой команды.
- Изменение `.sdds/tenants/palette.json` и раскрытия ссылок.
- Пересчёт цветов в другие цветовые пространства (OKLCH и т. п.): значения пишутся так, как их хранит сервер (HEX).

## Решения

### Поток данных

```mermaid
flowchart LR
    CFG[".sdds/config.json<br/>palette.tenant"] --> SEL{источник}
    FLAG["--tenant"] --> SEL
    SEL -- не задан --> BASE["GET …/catalog/palette<br/>общая палитра целиком"]
    SEL -- тема --> TEN["GET …/tenants/{id}/palette<br/>ThemePalette"]
    BASE --> MAP["PaletteColorsBuilder<br/>{ base: … } / { neutral: …, … }"]
    TEN --> MAP
    MAP --> FILE[".sdds/palette/colors.json"]
    FILE --> GEN["dsbuilder-web-generator palette | ds"]
    GEN --> PKG["src/palette/index.ts<br/>export const palette"]
```

`palette fetch` выбирает источник, читает одну из двух существующих ручек, строит объект групп в домене и пишет файл. Генератор читает только локальный файл и к серверу не обращается.

### Базовая палитра — каталог, а не палитра ДС

`GET …/design-systems/{designSystemId}/palette` отдаёт только ступени, на которые ссылаются значения токенов ДС в выбранной версии (на `base` — 51 ступень из 789). Для раскрытия ссылок в `tenants/palette.json` этого хватает, но в пакете тогда нет цветов, которых токены не используют. Поэтому `palette fetch` читает общий каталог `GET /api/projects/{projectId}/design-systems/catalog/palette`: все растяжки `general` и `additional`. Каталог не версионируется и не привязан к ДС: ответ не содержит `X-DS-Read-Context`, поэтому запрос идёт мимо проверки границы (`getDecoded` с `expectedSystem`/`expectedReadContext`), без `boundaryQuery`. Чтобы базовый режим по-прежнему проверял ДС и давал границу для вывода, он сначала читает `GET …/tenants` на границе — так же, как режим темы; ошибочный `--design-system` падает до записи файлов и конфига. Каталог закрыт для чтения без входа, поэтому при анонимных учётных данных базовый режим отказывает понятной ошибкой до сети, а режим темы работает как раньше. Открывать каталог (правка шлюза и теста закрытости) или подменять его неполной палитрой ДС отвергнуто: пользователи работают с ДС через вход в `dsbuilder`, а неполная палитра выглядела бы как полная. Палитра темы и так полная: её шаблон — копия всего каталога на момент создания темы.

### Содержимое группы — шаблон темы плюс растяжки группы

Для каждой группы берутся все растяжки `template`. Если в группе есть растяжка с тем же слотом `(type, shade)`, значения её ступеней заменяют значения шаблона; ступень, которой нет в растяжке группы, остаётся из шаблона. По тому же правилу сервер раскрывает ссылку токена группы, поэтому `palette.accent.green[500]` совпадает с цветом токена Accent со ссылкой `[general.green.500]`.

Отвергнутый вариант — класть в группу только её собственные растяжки. Тогда состав групп различается, а потребитель не находит `palette.neutral.red`, хотя такой цвет у токенов Neutral есть.

### Ключи

- Группа: системная — `systemKey`, пользовательская — `label` как есть, базовая палитра — `base`. Названия пользовательских групп уникальны без учёта регистра и не совпадают с названиями системных («Neutral», «Статус»…), но могут совпасть с ключом системной группы (`status`). Такой конфликт, как и совпадение `shade` у растяжек разных типов, приводит к ошибке без записи файла. Молча перезаписывать или переименовывать ключи нельзя: потребитель получил бы не те цвета.
- Растяжка: `shade` без типа (`red`, `h0`), как в `@salutejs/plasma-colors` и в файле-образце задачи. Имена `general` и `additional` сейчас не пересекаются.
- Ступень: строка числа, по убыванию (`1000` … `50`).

### Выбор темы

Порядок: `--tenant`, затем `palette.tenant` из конфига, затем базовая палитра. Значение сравнивается с `id`, затем с именем темы из `GET …/tenants`, затем с `alias` из `tenants` локального конфига. Список тем запрашивается всегда, когда нужна тема: без локального `.sdds` (`--design-system` + `--destination`) alias недоступны, а имя и `id` работают.

Отвергнутые варианты:
- только флаг — `ds fetch` тогда не может загрузить палитру темы без новых опций;
- только конфиг — разовая загрузка другой темы требует правки файла.

### Размещение в frontend-kt

Загрузка палитры живёт в `feature-theme`: палитра — часть темы, там уже есть HTTP-клиент с границей чтения версии, разбор `PaletteItem` и аутентификация `theme fetch`. `palette.tenant` и alias тем use case читает через порт `LocalPaletteConfigReader` поверх `ProjectConfigStore`, по образцу `LocalThemeAliasConfigRepository`: доменный `ProjectContext` этих полей не содержит. Отдельный модуль `feature-palette` отвергнут: он продублировал бы выбор учётных данных и границы чтения, а пользы от изоляции нет. CLI-команды — в новом пакете `:cli` `feature/palette/presentation`, по правилу «команда группы — свой пакет presentation».

`palette generate` использует общий `PlatformCapabilityRunner` с новой возможностью `Capability.PALETTE`. Web-делегат сопоставляет её с командой генератора `palette` (`generate:palette` в режиме `--tool`). Android и iOS её не объявляют, и общая последовательность проверок отвечает ошибкой возможности до запуска процесса.

### Запись `colors.json`

Файл пишется во временный файл с уникальным именем (`colors.json.<случайный суффикс>.tmp`) рядом и заменяет прежний переименованием `WorkspaceFileSystem.atomicReplace`: ошибка записи оставляет прежнюю палитру, а не обрезанный JSON, а параллельные запуски не пишут в один временный файл. Метод повторяет `CredentialStoreFileSystem.atomicReplace` из `core-auth`, и адаптеры берут те же вызовы: JVM `Files.move` с `ATOMIC_MOVE` и `REPLACE_EXISTING`, macOS `rename` с проверкой результата, Windows `MoveFileExW` с `MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH`, Node `renameSync`. Реализация по умолчанию в интерфейсе (копия и удаление) неатомарна и нужна только тестовым файловым системам; все боевые адаптеры её переопределяют. Адаптер macOS в `writeText` и `writeBytes` теперь проверяет результаты `fwrite` и `fclose`: там, где раньше была молчаливая порча файла, все вызывающие, включая запись конфига, тем и сессии, получат исключение. `sink()` и атомарная запись тем и компонентов — вне объёма.

### `ds fetch` и `ds generate`

`ds fetch` — это `:cli` `DsFetchCliCommand`: у `feature-ds` нет use case загрузки, фичи друг от друга не зависят. Команда добавляет палитру последним шагом: тема → компоненты → палитра, и передаёт `readContext` из результата загрузки темы в `FetchPaletteCommand`, как сейчас в `FetchComponentsCommand`. `--destination` уходит и палитре: файл пишется в `<destination>/.sdds/palette/colors.json`, рядом с темами. Ошибка палитры даёт код 1, но уже записанные тема и компоненты остаются, как при ошибке компонентов после темы.

Анонимный `ds fetch` публичной ДС до палитры завершался с кодом 0 и встроен в CI-скрипты с `set -e`. Базовой палитре нужен вход, поэтому `ds fetch` передаёт `skipBaseWithoutSignIn = true`: при анонимных учётных данных базовый режим возвращает `FetchPaletteResult.Skipped` без сети и без записи, команда печатает пропуск и завершается с кодом 0. Учётные данные выбираются без сети (`RuntimeCredentialProvider`), так что решение принимается в `loadBase` до первого запроса. Палитра темы (`palette.tenant`) читается анонимно и не пропускается. Отдельный `palette fetch` без входа по-прежнему отказывает: там пользователь прямо просит палитру. Отдельный флаг пропуска палитры отвергнут: он нужен только для этого случая и заставил бы менять существующие пайплайны.

`ds generate` в CLI не меняется: палитру в пакет добавляет сам генератор в команде `ds`, если файл есть. Если файла нет, генератор пропускает палитру с заметкой и удаляет старый `src/palette`, чтобы проекты, где палитру ещё не загружали, генерировались как раньше.

### Экспорт в web-пакете

`src/palette/index.ts`:

```ts
// Generated by DS Builder, do not change this manually!
export const palette = {
    neutral: { red: { 1000: '#120809', /* … */ 50: '#FFFFFF' }, /* … */ },
    Avatars: { /* … */ },
} as const;

export type Palette = typeof palette;
```

Корневой `src/index.ts` получает `export * from './palette';`, если каталог есть. `copy-linaria-components.sh` при наличии `src/palette` копирует его в `src-css/palette` и дописывает тот же экспорт в `src-css/index.ts` и `src-css/index.d.ts`. Иначе rollup не выпустит `palette/index.js`, а `tsc` всё равно создаст `palette/index.d.ts`, и типы обещали бы экспорт, которого нет. В `files` пакета добавляется `palette`, `prebuild` дополнительно удаляет `./palette`, и импорт `'<пакет>/palette'` разрешается в собранный `palette/index.js`, как уже работает `'<пакет>/theme'`. Числовые ключи ступеней в JS перечисляются по возрастанию: порядок «по убыванию» гарантируется только в `colors.json`. Поле `exports` в `package.json` не вводится: оно закрыло бы глубокие импорты, которые пакет сейчас допускает.

Пакет, сгенерированный генератором до палитры, нельзя дополнить одним `src/palette`: его `copy-linaria-components.sh` не копирует палитру в `src-css`, а `files` её не перечисляет, и сборка выпустит `palette/index.d.ts` без `palette/index.js`. Поэтому без `--package` перед добавлением палитры генератор проверяет заготовку в `--out`: устаревшей она считается, если в `package.json` есть массив `files` без `palette` или `scripts/copy-linaria-components.sh` есть и не содержит `src/palette`. Без `package.json`, без поля `files` (npm включает всё) или без скрипта проверять нечего. `generate:palette` на устаревшей заготовке отказывает до изменений. Подсказка предлагает перегенерировать весь пакет через `ds --package` и прямо говорит, что тот заменяет весь `src`: `--package` у части заменяет `src` этой частью, и `palette --package` поверх пакета с темой и компонентами оставил бы одну палитру. Для пакета из одной палитры подходит `palette --package`. `generate:ds` не падает: после этого change вошедший пользователь получает `colors.json` при каждом `ds fetch`, и отказ сломал бы `dsbuilder ds generate` для всех заготовок 0.4.x. Он генерирует тему и компоненты, а палитру пропускает с предупреждением. Править чужой `package.json` и скрипт молча отвергнуто: пользователь мог их менять.

Отвергнутый вариант — повторить `plasma-colors` с отдельными `general` и `additional`: пользователь выбрал один объект групп, а разделение по типу растяжки противоречит группам темы.

## Программное проектирование

```kotlin
// feature-theme/application
public class FetchPaletteUseCase internal constructor(
    projectContextReader: ProjectContextReader,
    credentialProvider: CredentialProvider,
    projectApiUrlProvider: ProjectApiUrlProvider,
    remotePaletteSource: RemotePaletteSource,
    localPaletteWriter: LocalPaletteWriter,
) {
    public suspend fun execute(command: FetchPaletteCommand): FetchPaletteResult
}

public data class FetchPaletteCommand(
    val apiKeyOverride: String?,
    val apiUrlOverride: String?,
    val designSystemUri: String? = null,
    val destinationDirectory: String? = null,
    val tenant: String? = null,
    /** Граница чтения, выбранная предыдущим шагом `ds fetch`. */
    val readContext: String? = null,
    /** `ds fetch` без `--color-space`: при анонимных учётных данных базовая палитра пропускается. */
    val skipBaseWithoutSignIn: Boolean = false,
)

public sealed interface FetchPaletteResult {
    public data class Fetched(val source: String, val groupCount: Int, val path: String, val readContext: String?) : FetchPaletteResult
    public data class Skipped(val message: String) : FetchPaletteResult
    public data class Failed(val message: String) : FetchPaletteResult
}

internal interface RemotePaletteSource {
    suspend fun fetchTenants(command: RemoteThemeCommand): RemoteThemeResult<List<Tenant>>
    suspend fun fetchBasePalette(command: RemoteThemeCommand): RemoteThemeResult<List<PaletteItem>>
    suspend fun fetchTenantPalette(command: RemoteTenantThemeCommand): RemoteThemeResult<TenantPalette>
}

internal interface LocalPaletteConfigReader {
    /** `palette.tenant` и alias тем из локального конфига; без конфига — пусто. */
    fun read(context: ProjectContext): LocalPaletteConfig
}

internal interface LocalPaletteWriter {
    fun write(context: ProjectContext, colors: PaletteColors, destinationDirectory: String?): LocalPaletteWriteResult
}

// feature-theme/domain
internal data class TenantPalette(val groups: List<PaletteGroup>, val template: List<PaletteRamp>)
internal data class PaletteGroup(val key: String, val ramps: List<PaletteRamp>)
internal data class PaletteRamp(val type: String, val shade: String, val steps: Map<Int, String>)
internal data class PaletteColors(val groups: List<Pair<String, List<PaletteRamp>>>)

internal object PaletteColorsBuilder {
    fun fromBase(items: List<PaletteItem>): PaletteColorsBuildResult
    fun fromTenant(palette: TenantPalette): PaletteColorsBuildResult
}

internal object PaletteTenantSelector {
    fun select(value: String, tenants: List<Tenant>, aliases: Map<String, String>): Tenant?
}

// core-workspace
public data class ProjectPaletteConfig(val tenant: String? = null)
// ProjectConfig: + val palette: ProjectPaletteConfig? = null

// core-platform
// enum Capability: + PALETTE("palette generation")
```

```ts
// js/cli/src/palette.ts
export async function main(args?: string[]): Promise<void>;
export async function readPaletteColors(sddsDirectory: string): Promise<PaletteColors>;
export function createPaletteSource(colors: PaletteColors): string;
```

Изменения затрагивают слои `feature-theme`: домен (сборка объекта групп, выбор темы), application (use case и порты), data (HTTP-источник, запись файла), di (регистрация в `ThemeApplicationModule`). Presentation — только в `:cli`, включая шаг палитры в `DsFetchCliCommand`. Новые операции `palette fetch` и `palette generate` добавляются в `CLI_ANALYTICS_OPERATIONS`.

## Риски / Компромиссы

- [Пользовательская группа переименована] → ключ в `palette` меняется, и код потребителя ломается при следующей генерации. Так задумано: имя группы — часть контракта пакета, переименование видно в журнале ДС.
- [В `general` и `additional` появится одинаковый `shade`] → загрузка падает явной ошибкой, а не тихо смешивает растяжки; формат ключей придётся расширить отдельным изменением.
- [`ds fetch` теперь делает больше запросов] → один-два дополнительных GET на ДС, на фоне загрузки компонентов это незаметно.
- [Тема или публикация без снимка палитры] → сервер отвечает `404`; CLI выдаёт понятную ошибку с именем темы и не подменяет палитру базовой, чтобы не выдать неверные цвета за цвета темы.
- [Конфиг с `palette` и прежний `dsbuilder`] → строгий кодек прежней версии не прочитает конфиг. Это осознанно: ослаблять кодек ради отката не будем. В заметках к выпуску указываем, что поле требует новой версии.
- [Старые генераторы] → `dsbuilder` новой версии со старым web-генератором получит отказ `palette generate` от инструмента. Генератор отвечает ошибкой неизвестной команды, а `toolchain install web` ставит новую версию; `ds generate` со старым генератором работает как раньше.

## План миграции

Миграции данных нет. Новая версия `@sddsjs/design-system-builder-generator` (minor) публикуется вместе с `dsbuilder`. Проекты без `palette` в конфиге получают базовую палитру при следующем `ds fetch`. Откат — вернуть прежние версии CLI и генератора и удалить поле `palette` из `.sdds/config.json`, если его добавляли; файл `.sdds/palette/colors.json` прежним версиям не мешает.
