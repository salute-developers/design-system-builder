> Backend задаётся через окружение: `export DSBUILDER_API_URL=http://localhost:8080`.
> CLI и MCP используют эту переменную; параметр `--api-url` удалён.

# DS Builder CLI

`dsbuilder` — CLI для локальной работы с проектом дизайн-системы DS Builder.

Если вам нужна генерация под iOS, начните с короткой инструкции
[«Генерация iOS: с чего начать»](./README-ios.md).

## Требования

Нативным сборкам `dsbuilder` для macOS и Windows ничего не нужно. Остальное зависит от того, что
вы делаете:

| Что | Нужно |
| --- | --- |
| JVM-сборка `dsbuilder` (Linux, CI) | Java 17+ |
| Node.js-сборка `dsbuilder` (Linux, macOS, Windows) | Node.js 22+ и npm |
| Генерация React (`--platform react`) | Node.js 22+ и `npm` в `PATH` |
| Генерация Android | JDK для `gradlew` проекта |
| Генерация SwiftUI | macOS на Apple Silicon |

Установщики `dsbuilder` после установки CLI ставят web-генератор для React командой
`dsbuilder toolchain install web` в каталог `~/.dsbuilder/toolchains/web` — без `sudo` и без настройки
npm. Без Node.js, без сети
или при ошибке npm они выводят предупреждение и завершаются успешно: CLI установлен, а генератор
можно поставить позже той же командой. Пропустить этот шаг — флаг `--without-web`
(`-WithoutWeb` в PowerShell).

## Установка через npm

```sh
npm install -g @sddsjs/design-system-builder-cli
dsbuilder --version
dsbuilder init
dsbuilder mcp serve
```

Java и Kotlin для запуска Node CLI не нужны. Генераторы остаются самостоятельными инструментами:
для React выполните `dsbuilder toolchain install web`, для Android нужен JDK проекта, для SwiftUI — macOS.
Установка CLI через npm сама не устанавливает генераторы и не открывает браузер.

Конкретная версия и разовый запуск:

```sh
npm install -g @sddsjs/design-system-builder-cli@1.2.3
npx --yes --package=@sddsjs/design-system-builder-cli@1.2.3 dsbuilder --help
```

Для запуска генераторов на Windows не отключайте optional dependencies npm: они содержат готовый
платформенный модуль. Установка не требует C/C++-компилятора. JVM-дистрибутив включает необходимые библиотеки.

Те же команды и `.sdds/config.json` работают в JVM/native и Node. Сессия `auth login` общая с
самостоятельным `dsbuilder-mcp`. Если `dsbuilder` уже установлен другим способом, выберите один
каталог установки в PATH; npm не должен принудительно удалять прежнюю команду. Для установки без
административных прав используйте доступный пользователю npm prefix.

Готовый `dsbuilder-cli-node.tgz` из GitHub Release можно установить через `npm install -g <путь-к-tarball>`.
Локально пакет готовится задачей `./gradlew :cli:packCliNodeNpm`, проверяется `:cli:npmPackCliNodeSmoke`.
Версия задаётся `CLI_RELEASE_TAG=cli-vX.Y.Z`; локальное значение по умолчанию — `0.1.0`.

Перед установкой нового выпуска повторно скачайте установочный скрипт. Сохранённые старые
`install.sh`/`install.ps1` не поддерживают поле `node` в новых метаданных; текущие скрипты принимают
и прежний формат манифеста, и новый. Это не влияет на установку через npm.

## Установка последнего стабильного CLI

Скачайте установщик из GitHub Releases:

```sh
curl -fsSL https://github.com/salute-developers/design-system-builder/releases/latest/download/install.sh -o install-dsbuilder.sh && sh install-dsbuilder.sh
```

```powershell
Invoke-WebRequest https://github.com/salute-developers/design-system-builder/releases/latest/download/install.ps1 -OutFile install-dsbuilder.ps1
./install-dsbuilder.ps1
```

Для скачивания скрипта конкретного тега используйте `/releases/download/cli-vX.Y.Z/`
вместо `/releases/latest/download/`.
Он выбирает GitHub Latest, закрепляет версию и скачивает архив с проверкой SHA-256.
macOS автоматически получает arm64/x64, Windows — x64, Linux — JVM (нужна Java 17+).
На macOS под Rosetta выбирается arm64. Windows arm64 и 32-bit не поддерживаются.

Конкретная версия CLI: `sh install-dsbuilder.sh --version 1.2.3` или
`./install-dsbuilder.ps1 -Version 1.2.3`.
Флаги `--without-ios`, `--without-web` и `-WithoutWeb` сохраняются; явная JVM-установка
на macOS/Linux доступна через `--target jvm`. Архивы и контрольные суммы находятся
в GitHub Releases, отдельного `stable.json` нет. gh, jq и Python установщику не нужны.

## Установка на macOS из release-архива

Распакуйте архив и запустите установочный скрипт:

```bash
unzip dsbuilder-cli-macos-arm64.zip
cd dsbuilder-cli-macos-arm64
./install.sh
```

По умолчанию скрипт устанавливает бинарник в `~/.dsbuilder/cli/macos/dsbuilder`
и создает symlink `~/.local/bin/dsbuilder`. Архив macOS arm64 также содержит
`dsbuilder-ios`: установщик кладёт его в `~/.dsbuilder/toolchains/ios/<версия>`
и переключает `current`. Установка не скачивает iOS CLI из сети. В архиве macOS x64
iOS CLI нет: опубликованный `dsbuilder-ios` рассчитан только на Apple Silicon и на
Intel Mac не запускается. Команда `dsbuilder toolchain install ios` на Intel Mac
завершится с сообщением об этом ограничении до загрузки архива.

Если на Apple Silicon нужен только основной CLI, установите его из arm64-архива
без вложенного iOS CLI:

```bash
./install.sh --without-ios
```

Обычный `./install.sh` из релизного arm64-архива устанавливает оба инструмента. Флаги
`--without-ios` и `--without-web` можно сочетать в любом порядке.

Пути можно переопределить:

```bash
DSBUILDER_INSTALL_DIR="$HOME/tools/dsbuilder" DSBUILDER_BIN_DIR="$HOME/bin" ./install.sh
```

Если `~/.local/bin` или выбранная директория не входит в `PATH`, добавьте ее:

```bash
echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc
source ~/.zshrc
```

Проверка установки:

```bash
dsbuilder --help
dsbuilder --version
```

## Установка на Windows x64 из release-архива

Распакуйте `dsbuilder-cli-windows-x64.zip` и запустите PowerShell в каталоге `dsbuilder-cli-windows-x64`:

```powershell
./install.ps1                # или ./install.ps1 -WithoutWeb, чтобы не ставить web-генератор
dsbuilder --help
dsbuilder --version
```

Сценарий копирует `dsbuilder.exe` в `%LOCALAPPDATA%\DSBuilder\cli` и добавляет каталог в пользовательский `PATH` без прав администратора. Для нового `PATH` откройте новое окно терминала. Каталог можно переопределить переменной `DSBUILDER_INSTALL_DIR`.

При работе с исходниками вместо release-архива выполните из каталога `frontend-kt` команду `.\install-local-cli.ps1`. Она собирает Windows executable через Gradle и устанавливает его тем же способом. Для сборки нужен JDK; установленный CLI работает без Java.

В настройке MCP-клиента укажите абсолютный путь к установленному файлу и аргументы `mcp`, `serve`, `--workspace` и абсолютный путь проекта. Например:

```json
{"command":"C:\\Users\\you\\AppData\\Local\\DSBuilder\\cli\\dsbuilder.exe","args":["mcp","serve","--workspace","C:\\work\\project"]}
```

Для запуска самого CLI и встроенного MCP не нужны Java или Node.js. Команды генерации Android вызывают `gradlew.bat` проекта и требуют JDK; генерация React вызывает `dsbuilder-web-generator.cmd` из `%USERPROFILE%\.dsbuilder\toolchains\web` и требует Node.js 22+. Генерация SwiftUI на Windows недоступна.

## User auth

Для сценариев без PAT можно сохранить локальную user session:

```bash
dsbuilder auth login
dsbuilder auth status
dsbuilder auth logout
```

Вход проходит в системном браузере. `auth status` не печатает access token или refresh token.

CLI и MCP используют общую сессию и блокировку её обновления. Если процесс аварийно
завершился, новый клиент автоматически освобождает блокировку по PID владельца.
Каталог `~/.sdds/sessions/*.json.lock` остаётся после успешных команд; занятая
блокировка находится в его дочернем каталоге `held`. После обновления CLI обновите
Node MCP, если используете его, и перезапустите MCP-процессы: старые клиенты
несовместимы с новым протоколом. Старый пустой lock-файл без PID автоматически
не удаляется: при timeout остановите старые CLI/MCP процессы и удалите только
указанный в ошибке обычный lock-файл, затем повторите команду. Файл сессии `.json` сохраняется.

## Инициализация дизайн-системы

Команда `init` создает локальный конфиг проекта в текущей директории. Запускайте
ее из корня проекта, в котором будет использоваться дизайн-система.

Для интерактивного выбора задайте PAT в `DSBUILDER_API_KEY` либо выполните
`dsbuilder auth login`, затем:

```bash
dsbuilder init
```

В терминале выберите доступный проект стрелками и нажмите Enter; на следующем
экране так же выберите дизайн-систему этого проекта. Для отмены нажмите Ctrl+C.
По умолчанию конфиг использует `auto`: PAT из окружения, а при его отсутствии — сохранённую OAuth-сессию. Можно заранее
указать один из ID: тогда соответствующий шаг выбора пропускается. Если терминал
не поддерживает интерактивное меню, укажите оба ID явно.

Чтобы записать вместо пользовательской сессии имя переменной с PAT,
добавьте `--api-key-env DSB_DEV_API_KEY` и задайте эту переменную перед рабочими
командами. Задайте эту переменную перед `init`: меню использует PAT для получения списков.

```bash
dsbuilder init --api-key-env DSB_DEV_API_KEY
```

После выбора проекта и дизайн-системы меню предлагает платформы. Стрелками ↑/↓
перемещайтесь по списку, пробелом отмечайте нужные платформы, Enter завершает выбор.
Можно нажать Enter без отмеченных платформ и указывать `--platform` в командах
генерации. Если при `init` уже передан хотя бы один `--platform`, меню платформ
пропускается и в конфигурации сохраняются переданные значения.

Для запуска без меню можно сразу передать ID:

```bash
dsbuilder init --project-id project-123 --design-system-id ds-456
```

Целевую платформу проекта стоит записать сразу: тогда командам генерации и документации
не нужен `--platform` при каждом запуске.

```bash
dsbuilder init --project-id project-123 --design-system-id ds-456 --platform swiftui
```

Опция повторяется, если проект ведёт несколько платформ:

```bash
dsbuilder init --project-id project-123 --design-system-id ds-456 \
  --platform compose --platform android-view
```

Допустимые значения: `compose`, `android-view`, `swiftui`, `react`.

По умолчанию CLI ожидает API key в переменной окружения `DSBUILDER_API_KEY`.
Имя переменной можно сохранить в конфиге проекта:

```bash
dsbuilder init \
  --project-id project-123 \
  --design-system-id ds-456 \
  --api-key-env DSB_DEV_API_KEY
```

После инициализации задайте API key:

```bash
export DSB_DEV_API_KEY="dev-token"
```

Также можно положить локальный `.env` в корень проекта рядом с `.sdds/`:

```dotenv
# .env.example — замените значение в локальном .env
DSB_DEV_API_KEY=example-pat
DSBUILDER_API_URL=https://api.example.test
```

CLI и MCP читают этот файл после обнаружения ближайшего `.sdds/config.json`, в том числе при запуске из вложенной
директории. Поддерживаются `NAME=VALUE`, необязательный `export`, одинарные/двойные кавычки и комментарии;
shell-команды и интерполяция не выполняются. Приоритет: аргумент команды → env процесса → `.env` проекта →
умолчание. Значение в `credential.name` ищется раньше общего `DSBUILDER_API_KEY`. `.env` исключён из Git;
на локальной машине ограничьте доступ к нему правами владельца. Команды `auth` и `init`, а также вызовы с явным
`--design-system` не читают проектный `.env`.

Проверить доступ к проекту можно командой:

```bash
dsbuilder status
```

Для разового запуска API key можно передать напрямую:

```bash
dsbuilder status --api-key dev-token
```

Если PAT отсутствует, `status` использует сохранённую user session. После `401` для user session
CLI делает один refresh/retry; для rejected PAT fallback на user session не выполняется.

## MCP server

CLI может запустить локальный MCP server поверх тех же shared use cases:

```bash
dsbuilder mcp serve --workspace /path/to/project
```

Команда работает по stdio. Stdout зарезервирован под JSON-RPC protocol messages; диагностический вывод не должен
смешиваться с MCP protocol stream.

Read-only tools:

- `design_system_get_context`, `project_get_status`
- `design_system_versions_list`, `design_system_version_get`, `design_system_changes_list`
- `tenants_list`, `token_groups_list`, `palette_get`
- `documentation_publications_list`, `documentation_search`, `documentation_fetch`, `documentation_get_navigation`, `documentation_get_page`
- `code_binding_search`, `code_binding_get`
- `tokens_list`, `token_get`, `token_values_get`
- `components_list`, `component_get`, `component_styles_get`, `component_variations_get`
- `component_properties_get`, `component_dependencies_get`, `component_configurations_list`, `component_config_get`, `component_tokens_get`
- `icons_search`

Поиск в публичном каталоге работает без входа. Пример аргументов `icons_search` для проекта из локальной конфигурации
`{"query":"закрыть","style":"outline","size":24}`. Вне проекта передайте также `projectId` или ссылку `designSystem`.
При явном проекте или ссылке MCP не читает локальный `.env`. Для выбора стенда задайте `DSBUILDER_API_URL`
в окружении процесса MCP. Поиск учитывает имя, ключ и синонимы. Можно уточнить категорию через `category` и число результатов через `limit`
(1–50, по умолчанию 20). В `items[].variants[]` поле `value` подходит для свойства компонента, а `svgUrl` ведёт к SVG.

`documentation_*` and `code_binding_*` read published documentation artifacts. Token and component tools read the
authoritative DS Builder model API through `/api/projects/{projectId}/design-systems/{designSystemId}/...`; they do not reconstruct model state from
published documentation.

`component_config_get` теперь принимает `appearanceId` и
необязательные `selectedValueIds` вместо прежнего `componentId`; ID конфигурации возвращает
`component_configurations_list`. Для страниц `documentation_search` передавайте фактический `publicationId`
из первого ответа вместе с исходными фильтрами. Если публикация уже недоступна, начните новый поиск.
`component_properties_get` по умолчанию возвращает краткий список (`id`, `name`, `type`, `defaultValue`);
`detail=full` добавляет платформенные параметры, описания и даты. Поиск документации без версии использует
последнюю активную публикацию выбранной платформы и сообщает, если документация ещё не опубликована.

## Загрузка темы

Команда `theme fetch` загружает темы из DS Builder API и записывает локальные
`.sdds`-файлы согласно конфигу проекта.

```bash
dsbuilder theme fetch
```

С явным API key:

```bash
dsbuilder theme fetch --api-key dev-token
```

После загрузки можно посмотреть tenant aliases:

```bash
dsbuilder theme alias list
```

Задать локальный alias для tenant:

```bash
dsbuilder theme alias set --tenant-id tenant-123 --alias default
```

Удалить alias:

```bash
dsbuilder theme alias unset default
```

## Загрузка палитры

Команда `palette fetch` загружает палитру дизайн-системы и пишет `.sdds/palette/colors.json` — один объект
групп `{ <группа>: { <растяжка>: { <ступень>: <цвет> } } }`:

```bash
dsbuilder palette fetch
dsbuilder palette fetch --tenant main
dsbuilder palette fetch --color-space oklch
dsbuilder palette fetch --design-system <ссылка> --destination ./out   # ./out/.sdds/palette/colors.json
```

Источник палитры:

1. `--tenant <id, имя или alias темы>`;
2. иначе поле `palette.tenant` в `.sdds/config.json`:

   ```json
   { "palette": { "tenant": "main" } }
   ```

3. иначе базовая палитра — общая палитра стенда целиком (все растяжки `general` и `additional`, а не только те, на
   которые ссылаются токены ДС) одной группой `base`. Перед чтением каталога команда проверяет, что дизайн-система
   доступна. Базовая палитра требует входа (`dsbuilder auth login` или `--api-key`): без него команда завершается
   ошибкой, а палитра темы публичной ДС загружается и анонимно. Шаг палитры в `ds fetch` без входа базовую палитру
   пропускает (см. «Дизайн-система целиком»).

Для темы в файл попадают все группы её палитры: системные `neutral`, `accent`, `status`, `data`, `syntax` и
пользовательские под своими названиями. В каждой группе — все растяжки шаблона темы с цветами, которые получают
токены этой группы: `colors.accent.green["500"]` совпадает с цветом токена Accent со ссылкой `[general.green.500]`.
Цвета записываются так, как их хранит сервер (HEX).

Если у темы нет палитры в выбранной версии, команда завершается ошибкой и не подменяет палитру базовой.

Базовая палитра бывает в двух цветовых пространствах: `hex` — палитра, на которую ссылаются токены и темы, и
`oklch` — палитра дизайнеров (только `general`, есть `violet` и ступени 125 и 175 у серых растяжек). Это разные
палитры, а не пересчёт одной в другую. В `colors.json` попадает одна из них, значения записываются строками
`oklch(L% C H)` как есть. Пространство задаёт флаг `--color-space hex|oklch`, без него — `hex`. Флаг действует
только на этот запуск и в `.sdds/config.json` не записывается (даже когда команда сама создаёт конфиг с
`--destination`): конфиг общий для всех платформ проекта, а OKLCH-палитру поддерживает только web.

Неизвестное значение — ошибка до обращения к серверу. Палитра темы бывает только в HEX: `--tenant` или
`palette.tenant` вместе с `--color-space oklch` дают ошибку `Theme palettes are available only in hex` до
обращения к серверу. Если сервер ещё не умеет отдавать OKLCH-палитру, команда завершается ошибкой и `colors.json` не меняет.
Новая палитра пишется во временный файл рядом и заменяет `colors.json` только после успешной записи: при ошибке
записи прежний файл остаётся целым.
Вывод называет пространство рядом с источником: `Palette: base (oklch)`.

Поле `palette` требует `dsbuilder` с его поддержкой: прежние версии такой `config.json` не прочитают.
`.sdds/tenants/palette.json`, которым генераторы тем раскрывают ссылки на палитру, команда не трогает.

Сгенерировать палитру в web-пакет:

```bash
dsbuilder palette generate --platform react --output ./web
dsbuilder palette generate --platform react -- --package --name brand
```

Пакет экспортирует объект `palette` со всеми группами: `import { palette } from '@sddsjs/brand/palette'` или из
корня пакета. Android и iOS палитру пока не генерируют.

## Загрузка компонентов

Команда `components push` берёт native-конфигурации компонентов, преобразует их в общий формат
DS Builder и загружает одним запросом.

По умолчанию читается локальная директория `.sdds/components`:

```bash
dsbuilder components push
```

Другая директория:

```bash
dsbuilder components push --from ./configs
```

### Платформа

Компонент в DS Builder идентифицируется парой «имя и платформа»: у `Avatar` для `compose` и у `Avatar`
для `android-view` свои свойства, вариации и конфигурации. Поэтому `push` и `fetch` всегда передают
платформу. Она берётся из `platforms` в `.sdds/config.json`:

- одна платформа в конфигурации используется как есть;
- несколько платформ: нужна опция `--platform` (`compose`, `android-view`, `swiftui`, `react`), иначе команда
  отказывает до обращения к backend;
- `--platform` переопределяет конфигурацию.

В словаре backend платформы называются `compose`, `xml` (Android View), `ios`, `web`. Перед отправкой
команда печатает строку `Platform:`.

Директория должна содержать `meta.json` и все перечисленные в нём файлы конфигураций.
`meta.json` задаёт состав пакета и идентичность каждого компонента — пару `componentName`
и `styleName`.

### Компоненты должны быть заведены заранее

Команда загружает оформление: appearances, стили и значения свойств. Сами компоненты и их
свойства она не создаёт — они приходят из кода компонентов и заводятся отдельно.

Поэтому конфигурация компонента, которого нет в DS Builder, отклоняется:

```
Rejected: 1
  bottom-sheet (modal-bottom-sheet): Component 'bottom-sheet' is not present in the global layer
```

Остальные конфигурации пакета при этом загружаются. Свойство, которого нет у компонента,
не отклоняет конфигурацию: значения для него пропускаются, а имя возвращается в отчёте.
И то, и другое означает, что дизайн ушёл вперёд кода — с этим нужно к разработчикам компонента.

### Dry run по умолчанию

Команда пишет в backend, поэтому реальная запись требует явного `--apply`:

```bash
dsbuilder components push           # план, ничего не пишется
dsbuilder components push --apply   # запись
```

Оба режима возвращают одинаковый отчёт, поэтому план совпадает с тем, что произойдёт при
применении. Одновременные `--apply` и `--dry-run` отклоняются.

### API URL передаётся явно

Умолчание в коде указывает на общую установку, поэтому для записи оно запрещено: нужен
переменная `DSBUILDER_API_URL`. Без неё команда отказывает и не отправляет
запрос.

Перед отправкой печатаются обе стороны — что отправляется и куда:

```
Package: sdds_sbcom
Source: /path/to/.sdds/components
Configurations: 47
API URL: https://your-gateway (from DSBUILDER_API_URL)
Project: f7328fe3-eedf-46b3-8fc4-e447357b4b0b
Design system: 7115755a-621f-49b1-b0e3-5c28c52b17af
```

Автоматической сверки имени дизайн-системы нет: `meta.json.name` имеет вид `sdds_serv`, тогда как
имя дизайн-системы в базе устроено иначе, то есть сопоставимого поля нет. Сравнение остаётся за
человеком, для чего обе стороны и печатаются рядом.

### Отчёт о загрузке

```
Created: 46
Updated: 0
Unchanged: 1
Rejected: 0
Status: components pushed
```

Единица учёта — конфигурация компонента. `Created`, если такого оформления в дизайн-системе
не было; `Unchanged`, если значения совпали с прежними; `Updated` в остальных случаях.
Отклонённые перечисляются с причиной, полученной от backend.

Повторный запуск без изменений в конфигурациях даёт `Unchanged` по всему пакету и ничего
не меняет в базе.

### Требуемые scope ключа проекта

```
projects:read
design-systems:read
components:read
components:write
```

`tenants:read` и `tokens:read` нужны дополнительно, если тем же ключом выполняется `theme fetch`.

### Ограничения

- Одна дизайн-система на один пакет: `sdds_serv` и `sdds_sbcom` — разные дизайн-системы,
  загружать их в одну запись не следует.
- Конфигурации должны содержать блок `bindings`. Без него оси вариаций не определяются,
  и команда отказывает с сообщением `Configuration declares N variations but no bindings`.
- Одна некорректная конфигурация отменяет загрузку всего пакета: частичная загрузка
  компонентной модели хуже отказа. В сообщении называются компонент, стиль и файл.

## Импорт API компонентов

Команда `components import-api` заводит в DS Builder глобальный слой компонентной модели —
компоненты, их свойства, состояния и платформенные имена свойств — по файлу API-меты платформы.
Слой общий для всех дизайн-систем всех проектов, поэтому команду может выполнить **только системный
администратор** (realm-роль Keycloak `system_admin`). Ключ проекта не принимается вообще: на gateway он
получает `401`. CLI роль сам не проверяет, её проверяет сервер.

`components push` и `components fetch` этот слой используют: свойства и состояния, которых в нём нет,
попадают в отчёт `push` как `unknownProperties` и `unknownStates`.

Нужна user session администратора на **том же API URL**, который задан через `DSBUILDER_API_URL`:

```bash
dsbuilder auth login
dsbuilder components import-api --from path/to/uikit-compose-api-meta.json --platform compose \
  --library-id uikit-compose --core-version 0.55.0 --channel stable # план, ничего не пишется
dsbuilder components import-api --from path/to/uikit-compose-api-meta.json --platform compose \
  --library-id uikit-compose --core-version 0.55.0 --channel stable --apply   # запись
```

Команде не нужны проект, `.sdds/config.json`, Gradle и дизайн-система: только файл, платформа и API URL.
`--from`, `--platform`, `--library-id`, `--core-version` и `--channel stable|dev` обязательны. Поддержаны `compose`, `android-view`, `swiftui` и `react`; остальные
платформы команда отклоняет до чтения файла и обращения к backend.

Файл меты — вывод генератора меты платформы (`uikit-compose-api-meta.json`, `uikit-api-meta.json`,
`ios-api-meta.json`) или вывод плагина `dsBuilder`; нормализатор читает эти формы. Для `react` это
`web-api-meta.json`, который строит `npm run generate:api-meta -- --package @salutejs/plasma-new-hope` в `js/cli`
(см. `js/cli/README.md`). Платформа должна совпадать с файлом: меты платформ разные, и файл другой платформы
команда отклоняет с указанием пути. Версию меты определяет выбранный файл, поэтому проверяйте, что он от нужного
релиза библиотеки или пакета компонентов.

Мету iOS собирает генератор репозитория plasma-ios (`scripts/generate_api_meta.sh`), результат лежит
в `DesignSystemBuilder/.sdds/ios-api-meta.json`. В базу из неё не идут параметры без кода на платформе:
они описывают свойство, которое знает дизайн-система, но не реализует библиотека, и команда печатает
их число строкой `Skipped: N properties without platform code`.

Платформенные имена свойств попадают в базу под платформой запроса: `compose` для Compose, `xml` для
Android View (XML-атрибуты вроде `sd_labelColor`), `ios` для SwiftUI (имена свойств в коде) и `web` для web
(ключи CSS-токенов вроде `buttonColor`). У одного свойства имён может быть несколько: на iOS один ключ
конфигурации раскладывается по нескольким свойствам кода (`toggleIconColor` → `toggleColorChecked`,
`toggleColorIndeterminate`).

Особенности веб-меты: запись в ней — токен, и токены сводятся в свойство по `id` (`@styleProp`). Части
типографики дают несколько имён одного свойства (`buttonFontFamily`, `buttonFontSize`, …). Токены с
`@styleState` несут значение свойства в состоянии и именами не становятся; свойство только из таких
токенов пропускается (`Skipped: N properties with state tokens only`). Состояния взаимодействия
(`hovered`, `pressed`, `focused` и др.) общие для всех компонентов и состояниями компонента не заводятся.
Компонент без токенов (файл токенов без словаря, например `AvatarGroup`) заводится в базе без свойств.
Веб-компоненты в базе уже есть из сидов: начинайте с dry run и сверяйте `Created components` и
`Property type mismatches`, чтобы имена из меты не завели дубли.

Перед отправкой команда печатает платформу, путь файла меты, число компонентов, свойств и состояний
и API URL. На backend уходит одно имя файла без каталогов. Данные идут одним запросом.

Отчёт:

```
Created components: 0
Created properties: 12
Created states: 3
Created platform names: 12
Unchanged properties: 1251
Rejected: 0
```

Импорт создаёт неизменяемый релиз Core с координатами `(libraryId, platform, version)`.
При успешном `--apply` CLI выводит координаты, канал и `Core release ID` из ответа сервера.
Dry run показывает координаты и канал без ID регистрации.
CLI передаёт координаты отдельно, исходные байты меты и их SHA-256, а также нормализованный состав.
Формат файла сохраняется: массив для Compose/React/SwiftUI, объект с `components` для Android View.
Одна платформа в каталоге соответствует одной библиотеке; смена `libraryId` отклоняется.

Устойчивые ID компонентов и свойств сохраняются. Новый Core может убрать свойство или изменить его
поддерживаемый тип: опубликованные версии ДС продолжают читать прежний Core, черновики — новый.
Неизвестный нормализованный тип или противоречащие определения отклоняют весь релиз. Повтор тех же
координат и содержимого ничего не создаёт и не переключает текущий Core назад; другое содержимое
под теми же координатами отклоняется. Dry run не сохраняет релиз или изменения каталога.

Импорт не меняет настройки, revision или журнал ДС, не публикует ДС и не запускает выпуск её пакета.
Отдельная публикация с пустым журналом по-прежнему запрещена. Общие состояния остаются системными;
вложенность описывает Core, а выбранные вложенные оформления относятся к настройкам ДС.

### Отказ доступа

Если у пользователя нет роли `system_admin`, сервер отвечает `403`, и CLI показывает причину сервера:

```
Status: forbidden. Credential has no access to this project. Server: System administrator role is required
```

Первая часть сообщения общая для всех команд; причина после `Server:` — из ответа backend. Если user
session для этого API URL нет, команда подскажет `dsbuilder auth login` и ничего не
отправит.

### Что при импорте View не попадает в базу

Мета View описывает `declare-styleable`, а не компоненты, и часть записей не ложится в модель. Команда
печатает сводку пропущенного после отчёта:

```
Skipped: 55 properties of type unknown
Skipped: 20 properties of sub-style records
```

- `properties of type unknown`: строковые атрибуты (`label`, `title`, `caption`, анимации), у которых нет
  темизируемого значения и типа в схеме БД;
- `properties of sub-style records`: параметры вложенных семей стилей внутри компонента (`CardContent`,
  `TextFieldChips`); смешивать их со свойствами самого компонента нельзя.

Пропущенное не считается отказом backend и не влияет на `--strict`. Про данные View стоит знать ещё два
факта. У части свойств несколько XML-атрибутов (`Avatar.width`: `android:minWidth` и `android:maxWidth`),
и в базе заводится платформенное имя на каждый. А один атрибут может соответствовать двум свойствам
(`ScrollBar.shape` и `ScrollBar.shapeAppearance` оба `sd_shapeAppearance`): для базы это допустимо.

Порядок импорта платформ не важен: у каждой платформы свои компоненты, и импорты друг на друга не влияют.
Раздел `Property type mismatches` показывает расхождения только внутри платформы, например при новом типе
свойства в новой версии библиотеки.

### Устаревшие свойства

Если генератор меты пометил свойство устаревшим (поле `deprecated` с сообщением), импорт сохраняет это на
уровне платформенного имени. У Compose устаревает свойство целиком (`@ApiDeprecated`), у View — конкретный
XML-атрибут: `sd_textColor` может быть устаревшим, а `android:textColor` того же свойства нет. Пустое
сообщение означает «устарело без сообщения».

При каждом импорте статус обновляется по мете: пометка ставится, сообщение меняется, а если в мете пометки
больше нет, она снимается. Отчёт показывает счётчики, если они не нулевые:

```
Deprecated marked: 2
Deprecated message changed: 1
Deprecated cleared: 4
```

Снятие автоматическое: **последний импорт побеждает**. Мета, собранная старой версией библиотеки, поля
`deprecated` не знает и снимет пометки, поставленные более новой метой, поэтому импортируйте файл нужного
релиза и сначала смотрите dry run: он показывает те же счётчики без записи.

### Поддержка состояний

Импорт переносит в базу признак поддержки состояний свойства: в каких состояниях генератор платформы выражает
значение и допустимы ли их сочетания. По нему редактор показывает кнопку «Добавить состояние» и проверяет запись.
Признак выводится так:

- Compose, View и SwiftUI — только если мета собрана генератором с полем `stateSupport` (общие состояния
  генератора и флаг сочетаний). Список свойства складывается из этого поля и того, что мета уже описывает:
  перегрузок `StatefulValue`/`InteractiveColor` и `stateEnum` у Compose, типа свойства, `stateSets` и `stateValues`
  у View, типов `Stateful*`, поля `state` и `stateEnum` у SwiftUI. Мета без поля признак не меняет;
- web — всегда: список составляют состояния токенов свойства, сочетания запрещены (у токена одно `state`).

Общие состояния из меты, которых ещё нет в базе, импорт заводит и учитывает в `Created states`. Отчёт показывает
изменения признака у существующих свойств и имена, которые не нашлись ни среди общих состояний, ни среди
состояний компонента:

```
State support changed: 12
Unresolved states of state support (informational): 1
  CheckBox.toggleIconColor: text-inlined
```

Обе строки справочные: код выхода и `--strict` от них не зависят.

### Чего нет в мете

После отчёта команда справочно печатает, что есть в базе для платформы, но отсутствует в мете:

```
Absent from meta (informational, nothing was removed): 2
  Box
  Avatar.size
```

Запись `Box` — компонент платформы целиком, `Avatar.size` — свойство импортируемого компонента. Ничего не
удаляется, код выхода и `--strict` от этого списка не зависят.

Параметры: `--map-type from:to` (заменить тип свойства до отправки, можно повторять), `--strict`
(завершиться с кодом 1, если что-то отклонено).

## Публикация Compose preview plugin

Команда отправляет билд плагина Compose-превью на бэкенд: архив `preview-compose-plugin.zip`, собранный в
`plasma-android`, и мета компонентов из него. Бэкенд связывает билд с релизом Core, кладёт файлы в хранилище
и делает билд активным. Клиент редактора получает адрес плагина у бэкенда.

```bash
# Пробная отправка: бэкенд проверяет архив и мету и ничего не записывает.
dsbuilder preview-plugin publish --platform compose --from preview-compose-plugin.zip --channel stable --api-url https://api.example.com

# Запись билда.
dsbuilder preview-plugin publish --platform compose --from preview-compose-plugin.zip --channel stable --api-url https://api.example.com --apply
```

CI указывает `--source develop`, `--source release` или `--source pull-request`. Для PR обязательны `--pull-request <номер>` и `--source-commit <полный SHA>`. SHA должен совпадать с коммитом в `preview-plugin.json`.

Manifest архива содержит `coreRelease: {libraryId, platform, version}`; `version` этих координат
совпадает с `uikitComposeVersion` или `plasmaNewHopeVersion`. Это версия Core, тогда как верхнеуровневая
`version` manifest остаётся идентификатором сборки превью. Платформа координат — `compose` или `web`.

Перед отправкой CLI проверяет архив локально: в нём должны быть `preview-plugin.json` и `api-meta.json`, а sha256
файла меты обязан совпасть с `apiMetaSha256` manifest. Мета нормализуется так же, как в `components import-api`.
Поддержаны платформы `compose` и `react`. Укажите `--api-url` и `--channel stable|dev`.

Локальный setup использует `--print-core-import-request` для подготовки тела запроса регистрации Core из ZIP.
В этом режиме CLI пишет JSON в стандартный вывод без обращения к серверу. Нужны платформа, архив и канал.
Параметр `--apply` с этим режимом несовместим.

Итог: `published` (записан новый билд), `activated` (снова активирован старый билд), `unchanged`
(билд уже опубликован и активен) или `replaced` (в `dev` заменились файлы билда с тем же ID и метой).
В `stable` содержимое уже опубликованного билда неизменяемо. Для изменения меты зарегистрируйте новую версию Core.

### Авторизация

В CI команда входит служебной учёткой Keycloak с ролью публикации. Системный администратор сначала
регистрирует Core через `components import-api --apply` с исходной метой из ZIP, её координатами
и тем же каналом. Служебная учётка публикует preview для этого релиза. Системный администратор
также может зарегистрировать новый Core вместе с первым preview за один вызов `--apply`.

```bash
export DSBUILDER_CLIENT_ID=dsbuilder-preview-publisher
export DSBUILDER_CLIENT_SECRET=...   # секрет передаётся только через окружение
dsbuilder preview-plugin publish --platform compose --from preview-compose-plugin.zip --channel stable --api-url https://api.example.com --apply
```

CLI получает короткоживущий токен (`client_credentials`) через `/auth/token` и не сохраняет его на диск. Секрет
нельзя передать аргументом (`--client-secret` отклоняется). Задать нужно обе переменные: одна из двух считается
ошибкой, а не поводом перейти на сессию. Если переменных нет, используется сохранённая сессия системного
администратора (`dsbuilder auth login`), поэтому ту же команду можно выполнить вручную.

### CLI в CI

Релиз `cli-vX.Y.Z` репозитория содержит `dsbuilder-cli-jvm.zip`: распакуйте архив и запустите
`cli-jvm/bin/dsbuilder` с Java 17. Закрепите версию релиза в workflow.

## Загрузка каталога иконок

Команда отправляет каталог иконок на бэкенд. Источник — пакет `@salutejs/sdds-icons` (в репозитории `plasma` это
`packages/sdds-icons`) с каталогами `svg/16`, `svg/24`, `svg/36`. Бэкенд за один шаг кладёт SVG в хранилище, заменяет
каталог и делает его активным; редактор и страница иконок берут каталог и изображения у бэкенда. Значения иконок в
конфигурациях компонентов не меняются.

```bash
# Пробная отправка: бэкенд считает различия с активным каталогом и ничего не записывает.
dsbuilder icons publish --from-dir packages/sdds-icons --api-url https://api.example.com

# Запись каталога.
dsbuilder icons publish --from-dir packages/sdds-icons --api-url https://api.example.com --apply
```

Параметры:

- `--from-dir <каталог>` — корень пакета; имя файла `*.svg` без расширения — каноническое имя иконки, подкаталог —
  размер. Категория и синонимы читаются из элемента `<metadata>` каждого SVG (размер `24`, иначе первый найденный).
  Иконки без части размеров или без метаданных попадают в каталог с предупреждением. Файл больше 64 КиБ или каталог
  без SVG — ошибка до обращения к сети.
- `--from <icons-manifest.json>` — готовый манифест вместо каталога (ровно один из `--from-dir` и `--from`).
- `--api-url` — адрес бэкенда, обязателен: команда пишет на бэкенд.
- `--package-version <версия>` — версия пакета; без неё берётся `version` из `package.json` каталога, иначе `unknown`.
- `--write-manifest <файл>` — дополнительно записать собранный манифест (только с `--from-dir`).
- `--allow-removing-used` — разрешить удаление иконок, на которые ссылаются конфигурации компонентов.
- `--apply` — записать каталог; без него выполняется пробная отправка.

Формат манифеста (`schemaVersion` 1; в `sizes` лежит содержимое SVG):

```json
{
  "schemaVersion": 1,
  "source": { "package": "@salutejs/sdds-icons", "version": "0.14.0" },
  "icons": [
    {
      "name": "AddOutline",
      "category": "Actions & Feedback",
      "aliases": ["add", "добавить"],
      "sizes": { "16": "<svg …>", "24": "<svg …>", "36": "<svg …>" }
    }
  ]
}
```

Итог: `published` (новый каталог записан и активен), `activated` (ранее загруженный каталог снова активен: откат
повторной загрузкой прежнего содержимого) или `unchanged` (такой каталог уже активен). Отчёт содержит число
добавленных, удалённых, изменённых и неизменных иконок, первые имена, используемые иконки, которые удаляет
загрузка, и сверку значений `icon` из конфигураций с каталогом. Если загрузка удаляет иконку, на которую есть
ссылки, бэкенд отвечает `409 icons_in_use`: команда завершается ошибкой, перечисляет иконки и число ссылок, а
запись возможна только с `--allow-removing-used`.

Авторизация та же, что у `preview-plugin publish`: служебная учётка из `DSBUILDER_CLIENT_ID` и
`DSBUILDER_CLIENT_SECRET` (нужны обе, секрет только через окружение), иначе сохранённая сессия системного
администратора. Загрузка доступна системному администратору и служебной учётке с ролью публикации; личный токен
(PAT) не принимается.

Пример шага CI после релиза `@salutejs/sdds-icons` (CLI закрепляется релизом `cli-vX.Y.Z`, как в публикации плагина):

```bash
export DSBUILDER_CLIENT_ID=dsbuilder-preview-publisher
export DSBUILDER_CLIENT_SECRET=...   # секрет окружения CI
dsbuilder icons publish --from-dir packages/sdds-icons \
  --package-version "$VERSION" --api-url "$DSB_API_URL" --apply
```

## Выгрузка конфигов компонентов

```bash
dsbuilder components fetch
```

Команда записывает пакет в `.sdds/components`; `--to` задаёт другую директорию пакета.
Legacy-снимок `component-configs.json` команда больше не загружает; ранее скачанный файл
не трогается, его можно удалить. При вызове `components fetch --design-system <uri> --to <directory>`
без локальной `.sdds` все backend-запросы используют выбранный контекст и credential.

Для платформы React команда дополнительно загружает web-адаптер для локальной web-генерации —
ответ `POST /api/projects/{projectId}/design-systems/{designSystemId}/component-config/web-adapter` как есть: имена и описания компонентов, дочерние
компоненты `compose` и шаблоны web-параметров по стилям — и пишет его в `.sdds/web/web-adapter.json`
рядом с найденным `config.json` (без локальной `.sdds` — в `<directory>/web` из `--to`).
Платформа выбирается как у `components generate`: `--platform`, иначе единственная
платформа из `platforms` в `config.json`. Для других платформ или если платформу выбрать нельзя,
запрос не выполняется и fetch не отказывает. Это временное решение до постоянных источников:
файл не входит в состав пакета, push его не читает, а ошибка запроса останавливает загрузку
до записи файлов.

## Генерация кода дизайн-системы

Код темы и компонентов генерирует инструмент платформы: Swift CLI для iOS, Gradle-плагин для
Android, web-генератор `dsbuilder-web-generator` для React. CLI выбирает его по целевой
платформе и передаёт пути рабочей копии.

```bash
dsbuilder theme generate
dsbuilder components generate
```

`components fetch` сохраняет происхождение Core рядом с конфигурациями в `core-context.json`.
Этот файл не меняет формат `meta.json` или `*_config.json`, которые читает генератор.
Новый fetch/export при блокирующих конфликтах завершается отказом; CLI не подменяет его старым снимком.

`components generate` использует выбранные локальные файлы без обращения к серверу, проверки текущего
Core или автоматического fetch. Можно генерировать из снимка Core A в репозитории с ещё не выпущенным
Core B. Совместимость результата с B проверяется локальной сборкой и тестами платформы.

Платформа берётся из `.sdds/config.json`. Если она там не объявлена или платформ несколько,
её нужно назвать явно:

```bash
dsbuilder theme generate --platform swiftui
```

Куда положить результат и каким инструментом это сделать, можно задать явно:

```bash
dsbuilder theme generate --output ./Themes --tool ~/.dsbuilder/toolchains/ios/dsbuilder-ios
```

Всё после `--` уходит платформенному инструменту без изменений:

```bash
dsbuilder theme generate -- --standalone --components
```

### React

Web-генератор — npm-пакет `@sddsjs/design-system-builder-generator` с командой
`dsbuilder-web-generator`. Установщики `dsbuilder` ставят его сами; вручную — так:

```bash
dsbuilder toolchain install web                 # последняя версия
dsbuilder toolchain install web --version 0.1.0 # конкретная версия
```

Нужны Node.js 22+ и `npm` в `PATH`. Генератор ставится в каталог пользователя
`~/.dsbuilder/toolchains/web` (`npm install --global --prefix`), поэтому права администратора и настройка
npm не нужны, даже если глобальный каталог npm принадлежит root. `dsbuilder` ищет команду там, затем в
`PATH`, затем в каталоге команд `npm prefix -g`: генератор, поставленный вручную через
`npm install -g @sddsjs/design-system-builder-generator`, тоже подойдёт. Тема и компоненты генерируются раздельно, `--output` становится `--out`
генератора, остальное после `--` передаётся как есть. Без `--output` результат пишется в
`output` рядом с `.sdds` проекта:

```bash
dsbuilder theme generate --platform react --output ./web
dsbuilder components generate --platform react --output ./web
dsbuilder components generate --platform react -- --package --name base
```

Без `--package` каждая команда заменяет только свою часть `src`. С `--package` в `--output` пишется
папка пакета одной части без сборки и архива: `package.json`, конфиги сборки, `scripts` и `src`;
`src` заменяется целиком, `node_modules` и остальное содержимое каталога остаются. Собрать и
упаковать папку — `npm install && npm pack` в ней.

Scope сгенерированного пакета — `@sddsjs` (пакет `@sddsjs/base`). Другой scope задаёт переменная
окружения `NPM_PACKAGE_SCOPE`:

```bash
NPM_PACKAGE_SCOPE=@acme dsbuilder ds generate --platform react -- --package --name brand
```

```powershell
$env:NPM_PACKAGE_SCOPE = '@acme'; dsbuilder ds generate --platform react -- --package --name brand
```

Для разработки генератора `dsbuilder` можно направить на каталог `js/cli` репозитория DS Builder:
`--tool <путь>` или `DSBUILDER_WEB_TOOL=<путь>`. Явный путь важнее установленного генератора, а неверный
путь — ошибка, а не переход к установленной версии. В этом режиме запускается `npm run generate:*`
из каталога `js/cli`. Подробности — в README `js/cli`.

### Дизайн-система целиком

```bash
dsbuilder ds fetch
dsbuilder ds fetch --color-space oklch   # базовая палитра в OKLCH на этот запуск
dsbuilder ds generate --platform react --output ./web
dsbuilder ds generate --platform react -- --package --name base
```

`ds fetch` выполняет `theme fetch`, затем `components fetch`, затем `palette fetch` с теми же опциями
контекста и ключа и той же версией (`--destination` уходит загрузкам темы и палитры, `--to` и `--platform` —
загрузке компонентов; источник палитры — `palette.tenant` конфига, цветовое пространство — флаг
`--color-space`, как у `palette fetch`). Неизвестное пространство и тема вместе с `oklch` дают ошибку до первой
загрузки. Если тема не загрузилась, остальное не загружается, код возврата 1. Ошибка палитры тоже даёт код 1, но тема и компоненты остаются записанными.

Без входа (публичная ДС) и без `palette.tenant` базовая палитра пропускается: команда пишет
`Palette: skipped, the base palette requires sign-in…` и завершается с кодом 0, поэтому анонимный `ds fetch` в CI
не падает. Прежний `.sdds/palette/colors.json`, если он есть, остаётся и попадёт в следующий `ds generate`. С явным
`--color-space` пропуска нет: без входа это ошибка с кодом 1.

`ds generate` одним вызовом делегата генерирует дизайн-систему целиком: тему, компоненты и — для React, если
есть `.sdds/palette/colors.json`, — палитру. Для React это `dsbuilder-web-generator ds` (или `npm run generate:ds` с `DSBUILDER_WEB_TOOL`) — с `--package` он
пишет папку одного пакета с темой и компонентами; имя пакета задаёт `--name` (обязательно с `--package`). Для Android запускаются таски темы и компонентов одним
вызовом `gradlew`, для iOS — `theme generate`, затем `components generate`: общей команды у
инструмента нет, при неудаче темы компоненты не запускаются.

### Какие инструменты доступны

```bash
dsbuilder toolchain list
dsbuilder toolchain doctor
dsbuilder toolchain doctor --platform compose
dsbuilder toolchain doctor --tool ~/tools/dsbuilder-ios
```

`doctor` ничего не генерирует: он спрашивает у каждого делегата, установлен ли его инструмент и
подходит ли версия. С `--tool` проверяется именно этот бинарь — тот, который потом и запустится.
Ненулевой код возврата означает, что хотя бы один инструмент непригоден.

### Установка платформенного инструмента

```bash
dsbuilder toolchain install ios
dsbuilder toolchain install ios --version release-01-09-2026
dsbuilder toolchain install ios --from ~/Downloads/dsbuilder-ios-cli-release-01-09-2026.zip
dsbuilder toolchain install web
```

Инструмент `ios` кладётся в `~/.dsbuilder/toolchains/<toolchain>/<версия>`, а симлинк `current`
переставляется на неё; прежние версии остаются на диске. Инструмент `web` ставится npm в
`~/.dsbuilder/toolchains/web` как в prefix (см. раздел «React»): версиями управляет npm, повторная
установка заменяет пакет. `--from` для него принимает путь к `.tgz` или каталогу пакета. После установки ни `--tool`,
ни переменные окружения не нужны — `doctor` и генерация находят инструмент сами.

`--from` ставит готовый архив (путь или URL) и в сеть за релизом не ходит: так же ставят
инструмент на машине без доступа к GitHub.

Инструмент iOS — `dsbuilder-ios` из релиза plasma-ios: ассет `dsbuilder-ios-cli-<tag>.zip`,
внутри бинарь и его `ios-api-meta.json`. Поставить его можно и вручную — CLI ищет инструмент
в порядке `--tool <path>`, `DSBUILDER_IOS_TOOL`, `~/.dsbuilder/toolchains/ios/current/dsbuilder-ios`,
затем `PATH`:

```bash
DSBUILDER_IOS_TOOL=~/tools/dsbuilder-ios dsbuilder theme generate
dsbuilder theme generate --tool ~/tools/dsbuilder-ios
```

## Публикация документации

Сначала соберите documentation bundle, затем отправьте его через project-scoped gateway API:

```bash
dsbuilder docs generate
dsbuilder docs publish
```

`docs generate` сначала просит инструмент платформы насытить дерево документации примерами,
скриншотами и info-артефактами, а затем собирает из него пакет. Для `design` дерево собирает сам CLI. Если для другой платформы инструмент
не зарегистрирован, шаг пропускается и пакет собирается из готового дерева — как раньше.

Готовое дерево задаётся явно, тогда платформенный шаг не выполняется:

```bash
dsbuilder docs generate --docs-dir ./build/docs
dsbuilder docs generate --no-aggregate
```

Платформа документации берётся из `.sdds/config.json`; `--platform` переопределяет её и
дополнительно принимает `design` — платформу без собственного инструмента. Проект, не объявивший
платформу, собирает `compose`-пакет, как и до появления делегатов.

Версия публикации берётся из `meta/platform-context.json`, который пишут сборки React и дизайна.
Инструменты Compose, View и SwiftUI её не сообщают, поэтому для них передайте `--artifact-version`,
обычно версию библиотеки темы. Если версия есть и в дереве, и в опции, они должны совпадать. Без
версии сборка завершается ошибкой: `0.0.0` больше не подставляется.

```bash
dsbuilder docs generate --platform compose --artifact-version 0.12.0
```

По умолчанию публикуется `.sdds/temp/docs-bundle.tar.gz`. Другой archive можно указать явно:

```bash
dsbuilder docs publish --bundle ./build/docs-bundle.tar.gz
```

Команда читает project id и credential reference из `.sdds/config.json`. API key разрешается из
configured environment variable, затем из `DSBUILDER_API_KEY`; разовый override задаётся через
`--api-key`. Gateway URL разрешается из `DSBUILDER_API_URL` или default CLI URL:

```bash
dsbuilder docs publish \
  --api-key dev-token
```

Опция ранней placeholder-реализации `--api-base-url` больше не поддерживается; используйте `DSBUILDER_API_URL`.

После приёма `docs publish` печатает `Bundle ID` и `Job ID` и ждёт, пока сервис обработает пакет:

- `Published` — документация опубликована: команда печатает `Publication ID` и предупреждения
  (например, битые ссылки) и завершается с кодом 0;
- `Processing failed` — обработка отклонила пакет: команда печатает код отказа и ошибки с путями
  и завершается с кодом 1;
- обработка не закончилась за `--wait-timeout` секунд (по умолчанию 600): команда печатает
  последний статус и завершается с кодом 1, а задание продолжает обрабатываться;
- статус нельзя прочитать (у ключа проекта нет права `documentation:read` или сеть недоступна):
  команда предупреждает и завершается с кодом 0, потому что пакет принят.

`--no-wait` возвращает прежнее поведение: команда завершается сразу после приёма. В CI, где
важен только факт загрузки, передайте `--no-wait`.

```bash
dsbuilder docs publish --wait-timeout 1200
dsbuilder docs publish --no-wait
```

### Сборка документации React из Plasma

В Plasma у каждой вертикали свой сайт в `website/<вертикаль>-docs`. Для SDDS SERV
команды подготовки из корня настроенного монорепозитория выглядят так:

```bash
npm --prefix website/sdds-serv-docs run build
npm --prefix website/sdds-serv-docs run generate-index
npm --prefix website/sdds-serv-docs run generate-mcp-data
```

Генератор читает собранные страницы Docusaurus из `build/`. Таблицы свойств, которые
на сайте подгружаются в браузере, берутся из паспортов компонентов в `mcpData/`.
Последние две команды нужны для включения этих таблиц. Версия `mcpData/manifest.json`
должна совпадать с версией пакета вертикали.

Из инициализированной рабочей копии `design-systems/<вертикаль>` выполните:

```bash
dsbuilder docs generate --platform react
dsbuilder docs publish
```

Для этой команды нужен web-генератор с подкомандой `docs` (с версии `0.2.2`).
При работе из исходников укажите `--tool /путь/к/design-system-builder/js/cli` у
`docs generate`. CLI определит сайт по имени каталога вертикали, прочитает имя и
версию библиотеки из `packages/<вертикаль>/package.json` и соберёт
`.sdds/temp/docs-bundle.tar.gz`. Для другой структуры каталогов задайте
`DSBUILDER_REACT_DOCS_SITE` (каталог сайта с `build/`) и
`DSBUILDER_REACT_DOCS_PACKAGE` (путь к `package.json` библиотеки).
У `dsbuilder docs generate` флаг `--output` задаёт путь к архиву. Дерево для сборки
генератор пишет в `.sdds/temp/docs`. Чтобы задать источники флагами `--site`
и `--package-json`, запустите генератор напрямую:

```bash
dsbuilder-web-generator docs --sdds .sdds --site ../site --package-json ../library/package.json
```

Пути страниц в bundle соответствуют маршрутам сайта. Например, для
`/components/button/` путь в структуре — `components/button.md`.
Чтобы добавить к этой странице особенности вертикали, положите текст в
`docs/components/button.md` рабочей копии и опишите его в `docs/structure.json`:

```json
{
  "schemaVersion": "1.0",
  "navigation": [
    { "title": "Кнопка", "path": "components/button.md", "merge": "append" }
  ]
}
```

`append` (по умолчанию) добавляет текст после основной страницы, `prepend` — перед ней,
`replace` заменяет содержимое. Флаг `hidden` скрывает страницу или группу в навигации.
Новый путь добавляет страницу. Относительные ссылки на изображения разрешаются от файла
Markdown. При отсутствии пользовательской структуры в bundle попадают страницы сайта.

### Документация дизайна по вертикалям

В репозитории `sdds-design-docs` каталог `core/` содержит общую навигацию
(`structure.json`), страницы Markdown и каталог `assets/`. В `verticals/<вертикаль>/docs/`
можно положить такую же структуру с дополнениями вертикали. Если каталога `docs/` нет, в пакет
входит только общий слой. Для изменения общей страницы укажите тот же `path` и правило
`merge` (`append`, `prepend` или `replace`). Узел с `hidden: true` скрывается из навигации.

Запускайте команды из каталога вертикали с проектом и дизайн-системой в `.sdds/config.json`.
При первом запуске привяжите вертикаль командой `dsbuilder init`. Версия архива задаётся явно,
например версией релизного тега.

```bash
cd verticals/sdds-serv
dsbuilder docs generate --platform design --artifact-version 1.2.0
dsbuilder docs publish --bundle .sdds/temp/docs-bundle.tar.gz
```

`--design-core <каталог>` и `--design-layer <каталог>` переопределяют пути к слоям по отдельности.
В Markdown используйте относительные ссылки на страницы из структуры своего слоя и файлы его
`assets/`. При сборке CLI переносит ресурсы в `assets/core/` и `assets/user/` и обновляет ссылки.

## Публикация Node CLI и web-генератора

Текущий GitHub Actions workflow `publish-cli-release.yml` запускается по `cli-vX.Y.Z` либо вручную
на выбранном существующем теге. Он проверяет оба пакета, готовит GitHub draft, публикует сначала
`@sddsjs/design-system-builder-generator` с версией из `js/cli/package.json`, затем
`@sddsjs/design-system-builder-cli` с версией из CLI-тега и проверяет публичную установку.
Только после успеха продвигается GitHub Release согласно прежним правилам Latest.

Перед выпуском настройте repository/environment secret `NPM_TOKEN` с правами автоматической
публикации обоих пакетов в scope `@sddsjs`. Секрет передаётся только шагам публикации как
`NODE_AUTH_TOKEN`; не добавляйте его или `.npmrc` в репозиторий. Отсутствие либо недействительность
авторизации останавливает публикацию.

Повтор сверяет `dist.integrity` готового tarball с registry: одинаковая версия пропускается,
различающееся содержимое требует новой версии. Workflow не поднимает версии и не понижает npm latest.
После частичного сбоя опубликованные пакеты остаются, повтор продолжает недостающие шаги.
Исторические теги без Node-дескриптора сохраняют прежний путь выпуска.

После разрешённого запуска проверьте `npm view @sddsjs/design-system-builder-cli@X.Y.Z version dist.integrity`,
установку точной версии и без версии в чистый npm prefix, `dsbuilder --version` и генерацию минимальной
темы установленным web-генератором. npm и GitHub не образуют общей транзакции; автоматического удаления
версий или отката npm latest при сбое GitHub нет.
