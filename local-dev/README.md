# Данные для локального контура

Комплектные архивы Compose и Web содержат координаты `coreRelease` в `preview-plugin.json`.
Собственные архивы для автоматической регистрации и публикации можно передать через
`--plugin-zip` и `--web-plugin-zip`. Пакеты темы и конфигураций
импортируются по явному запросу.

| Каталог | Что внутри | Кто использует |
|---|---|---|
| `compose-preview/preview-compose-plugin.zip` | Собранный Compose preview plugin (Kotlin/Wasm) вместе с `api-meta.json` | `./publish-preview-plugin.sh --platform compose --channel dev` |
| `web-preview/preview-web-plugin.zip` | Собранный web preview plugin (plasma `packages/sdds-preview-web-plugin`) вместе с `api-meta.json` | `./publish-preview-plugin.sh --platform react --channel dev` |
| `design-system/components/` | Пакет конфигураций компонентов: `meta.json` и `*_config.json` | `./seed-local-design-system.sh` |
| `design-system/theme/android/` | Значения токенов темы для Android (`android_color.json` и др.) | `./seed-local-design-system.sh` |
| `design-system/documentation.tar.gz` | Документация SDDS Serv с кодовыми ссылками токенов и стилей Compose | `./publish-local-documentation.sh` и `setup-local` |
| `icons/icons-manifest.json` | Стартовый набор иконок `@salutejs/sdds-icons` (185 иконок трёх размеров с SVG, категориями и синонимами) | `./publish-local-icons.sh` |
| `icons/starter-icons.txt` | Канонические имена иконок стартового набора, по одному в строке | `./refresh-local-dev-icons.sh` |
| `apply_theme_values.py` | Помощник, который переносит значения токенов темы в тему контура | `./seed-local-design-system.sh` |

Происхождение текущих файлов:

<!-- provenance:start -->
- Compose Core: `uikit-compose/compose` `0.58.0-dev.96c1098082f2ba51dfd42abb62b4dd34ce8b1050`, api-meta SHA-256 `1457b62d34448f7ab302cb0721c673e4574511c850a033ff54c70932b63f33e1`.
- Compose plugin: build `399db1306765`, SHA-256 `ae18b8f1d9498a0486b52e5f94c085aab2c6b90b42c018c350a8fc6b42f9e0e7`.
- theme: `sdds_serv` `0.9.0`, source `c19f56145435a9bbed5d0f3f9c54a2d63e24fea3`, archive SHA-256 `2bd7bdefa3c4c378a5886a3e3f734b2b5112b10783ca010df12b93ae2f4930e2`.
- components: `sdds_serv` `0.19.0`, source `c19f56145435a9bbed5d0f3f9c54a2d63e24fea3`, archive SHA-256 `7e5e04ae8656230f3d37ff81a3056d392baae41840fe8658ce4e91483b771e97`.
- Adaptation: `local-dev/design-system/legacy-core-overrides.json`, SHA-256 `4b02fb29f9c056b59cffac44bc7b590b936c8fcaea22d3e2faf39954a6631998`.
<!-- provenance:end -->

<!-- web-provenance:start -->
- Web plugin archive: build `692ae8a83bdf` (plasma commit `002521695bb6c6ae5f239087e5f95ef74916570e`), plasma-new-hope `0.395.0`, protocol 1, sha256 `bedaeae7e4a709d7b48128832a129d013e5a85848ad71b70ffe4848b18415c45`.
- Web API meta: sha256 `8cd28f02e4b92e490ab24277c8fef780e9e3ba355d5738144cd0f2a51ed91e65`; built by `npm run package` in plasma `packages/sdds-preview-web-plugin`.
<!-- web-provenance:end -->


## Переход на Core-релизы

Сервер и CLI требуют `coreRelease: {libraryId, platform, version}` в `preview-plugin.json`.
`version` внутри `coreRelease` должна совпадать с `uikitComposeVersion` или `plasmaNewHopeVersion`;
верхнеуровневая `version` остаётся ID сборки. `apiMetaSha256` считается по исходным байтам
`api-meta.json`, формат этого файла не меняется.

Комплектные архивы содержат `coreRelease`. Чтобы передать собственные ZIP, используйте
`--plugin-zip` и `--web-plugin-zip`. Контракт новых сборок поддерживают
[Web-упаковщик в plasma](https://github.com/salute-developers/plasma/pull/3431) и
[Compose-упаковщик в plasma-android](https://github.com/salute-developers/plasma-android/pull/978).

Миграция БД закрепляет существующие опубликованные границы за техническим снимком каталога
с недоказанным историческим происхождением; она не приписывает им будущий Core или preview.
Сохранённые локальные конфигурации продолжают генерироваться без сервера и без сравнения с
версией Core в локальном репозитории. Новый `fetch` при конфликте завершается отказом и не
перезаписывает сохранённый снимок.

## Как это работает

После успешной публикации Compose-превью setup автоматически привязывает существующую локальную
`sdds_serv_local` к точному Core из опубликованного ZIP (координаты и SHA-256 метаданных), если
Core ещё не выбран либо остался технический снимок миграции. Шаг меняет только выбор Core
черновика и проверяет доступность совместимого preview; конфигурации, токены и опубликованные
версии сохраняются. Явный выбор Core сохраняется. Без демонстрационной ДС ничего не создаётся;
`--skip-plugin` / `-SkipPlugin`, `--skip-design-system` / `-SkipDesignSystem` отключают этот шаг.

`setup-local.sh` и `setup-local.ps1` после импорта компонентов (либо при повторном запуске с уже существующей
`sdds_serv_local`) публикуют отсутствующую Compose-документацию для последней опубликованной версии этой ДС.
Без демонстрационной ДС шаг пропускается: другие ДС и черновики не меняются. Уже активная документация
сохраняется. Пропустить этот шаг можно через `--skip-documentation` / `-SkipDocumentation` или
`--skip-design-system` / `-SkipDesignSystem`.

Для принудительной повторной публикации: `./publish-local-documentation.sh`.
Свой пакет можно передать через `--bundle path/to/docs-bundle.tar.gz`. Помощник принимает только локальный
gateway (`GATEWAY_URL`, по умолчанию `http://localhost:8080`) и использует ту же локальную учётную запись, что seed.
Он заменяет идентификатор и версию в manifest пакета на текущие, загружает пакет через API и ждёт успешной
обработки; ошибка публикации останавливает setup. Перезапуск setup не требует повторной генерации Android-библиотеки.

Встроенный пакет документации получен из агрегатора `tokens/sdds.serv.compose` репозитория plasma-android
(`.sdds/temp/docs`, SB Serv theme `0.9.0`), собран командой `dsbuilder docs generate --platform compose --docs-dir …`.
Он содержит исходные `components-info.json`, `theme-info.json`, страницы и примеры; кодовые ссылки не вычисляются
из имён токенов или конфигураций. Для обновления пакета сгенерируйте документацию той же SDDS Serv и замените
`local-dev/design-system/documentation.tar.gz` результатом `docs generate`.

1. `setup-local.sh` или Windows-вариант `setup-local.ps1` поднимает контур, регистрирует Core из ZIP
   под локальным администратором и публикует оба плагина служебной учёткой через `dsbuilder preview-plugin publish`.
   Для комплектных архивов используется `dev`. Бэкенд кладёт файлы в бакет локального MinIO своей платформы
   (`compose-preview`, `web-preview`) и активирует билд. Клиент получает адреса у бэкенда и загружает плагины из MinIO.
2. Затем `setup-local.sh` загружает каталог иконок командой CLI (`dsbuilder icons publish --apply`, как это делает CI):
   бэкенд кладёт SVG в бакет `compose-preview` локального MinIO и заменяет каталог одной транзакцией. По умолчанию
   используется стартовый набор `local-dev/icons/icons-manifest.json`, и только если каталог пуст: повторный запуск не
   заменяет каталог, загруженный вручную. Весь набор грузится так: `./setup-local.sh --icons path/to/plasma/packages/sdds-icons`
   (или `./publish-local-icons.sh --from …`); `--skip-icons` пропускает шаг. Стартовый набор пересобирается командой
   `./refresh-local-dev-icons.sh --sdds-icons path/to/plasma/packages/sdds-icons` по списку `icons/starter-icons.txt`
   (PowerShell: `-Icons`, `-SkipIcons`).
3. Только при явном `--components-package DIR` (PowerShell: `-ComponentsPackage DIR`) либо
   `COMPOSE_COMPONENTS_PACKAGE` вызывается `seed-local-design-system.sh`: он создаёт дизайн-систему `sdds_serv_local` с одноимённой темой через API (другие дизайн-системы проекта, например `base`, не
   затрагиваются). Бэкенд создаёт
   стандартный набор токенов для стартовой палитры (`malachite`). Затем помощник `apply_theme_values.py` заменяет
   значения Android (их читает Compose-превью) значениями из пакета темы `sdds_serv`, сопоставляя токены по имени.
   После этого конфигурации загружаются командой `dsbuilder components push` с временным PAT
   (`components:write`, срок один час), переданным через `DSBUILDER_API_KEY`. Скрипт отзывает PAT
   при завершении, включая ошибку импорта. Конфигурации компонентов, которых нет
   в глобальном слое, отклоняются (в текущем пакете это `bottom-sheet`).

После импорта seed публикует версию `0.1.0` и оставляет активный черновик для редактирования.
Повторный запуск обновляет черновик, но не меняет уже опубликованную версию. Чтобы опубликовать
новую версию после повторного импорта:

```bash
./seed-local-design-system.sh --package ./local-dev/design-system/components --publish-version 0.1.1
```

Параметр `--publish-version` также поддерживается в `setup-local.sh` вместе с `--components-package`.
Версия должна иметь вид `MAJOR.MINOR.PATCH` без ведущих нулей. Ошибка публикации завершает seed
с ошибкой; импортированные данные остаются в черновике, временный PAT отзывается.

Проверка скрипта без живого контура:

```bash
python3 -m unittest discover -s local-dev -p 'test_seed_design_system.py' -v
```

Ограничения темы: токены форм, типографики, градиентов, теней, отступов и шрифтов совпадают с `sdds_serv`. 343 цвета в
пакете заданы ссылками на палитру (например, `[general.red.300]`), и сервер раскрывает их палитрой стартового
профиля, а не палитрой SDDS, поэтому эти цвета могут отличаться от настоящих. Значения для iOS и Web не меняются.
Девять токенов типографики и один токен формы, которых нет в пакете, сохраняют значения бэкенда.

Шрифты темы загружаются браузером с `cdn-app.sberdevices.ru`, поэтому для превью нужен доступ к этому адресу.

## Свои файлы

Опции `./setup-local.sh --plugin-zip FILE|URL`, `--web-plugin-zip FILE|URL`, `--components-package DIR` и `--theme-package DIR` (или переменные
`COMPOSE_PREVIEW_PLUGIN_ZIP`, `WEB_PREVIEW_PLUGIN_ZIP`, `COMPOSE_COMPONENTS_PACKAGE`) задают собственные файлы.
`--components-package` включает демонстрационный импорт; `--theme-package` требует явного пакета компонентов.
`--skip-plugin` и `--skip-design-system` отключают соответствующие шаги.
Для запуска с демо-импортом используйте
`./setup-local.sh --components-package ./local-dev/design-system/components`.
Без этой опции ДС и тема создаются пользователем, а начальные данные берутся из ресурсов backend;
значения Android и конфигурации из этого каталога поверх них не импортируются.

В PowerShell используйте `-PluginZip`, `-WebPluginZip`, `-ComponentsPackage`, `-ThemePackage`, `-SkipPlugin` и `-SkipDesignSystem`.
Существующие Bash-скрипты выполняются во вспомогательном Linux-контейнере, без изменений для Windows.

## Посмотреть файлы в MinIO

Опубликованные билды плагинов лежат в локальном MinIO, в бакете своей платформы: `compose-preview` и `web-preview`,
каталог `builds/<build-id>/`.

- Веб-консоль: http://localhost:9001 (порт меняется переменной `MINIO_CONSOLE_PORT`), логин `minio`, пароль `minio123`.
  Это фиксированные учётные данные локального контура из `backend-kt/docker-compose.local.yml`, на стендах они другие.
- Файлы бакетов открыты на чтение без логина: `http://localhost:9000/compose-preview/builds/<build-id>/index.html`,
  `http://localhost:9000/web-preview/builds/<build-id>/index.html`
  (порт S3 меняется переменной `MINIO_PUBLIC_PORT`, если 9000 занят).

## Обновление файлов

При создании окружения `setup-local.sh` (Windows: `setup-local.ps1`) автоматически публикует оба
плагина и импортирует вложенную API-мету. `publish-preview-plugin.sh` по умолчанию собирает JVM CLI
из текущего checkout (нужен JDK 17): установленный `dsbuilder` может ещё не переносить новые поля
меты, например `stateSupport`. Явный выбор CLI через `--cli` или `DSBUILDER_CLI` сохраняется.

Для обновления существующего окружения без сброса данных из корня DS Builder:

```bash
./publish-preview-plugin.sh --platform compose --channel dev --from ./local-dev/compose-preview/preview-compose-plugin.zip --register-core
./publish-preview-plugin.sh --platform react --channel dev --from ./local-dev/web-preview/preview-web-plugin.zip --register-core
```

Команды обновляют архивы в локальном MinIO, импортируют вложенную API-мету и активируют сборки.
Повторять импорт `sdds_serv_local` не требуется.

Из чекаута plasma-android (нужны JDK 17, Node и доступ к GitHub):

```bash
./refresh-local-dev-assets.sh --plasma-android ../plasma-android
```

Скрипт собирает архив плагина и скачивает тему и пакет компонентов из публичного репозитория theme-converter в
имени и версии, которые модуль токенов объявляет в `gradle.properties` (`theme-name`, `theme-version`,
`components-name`, `components-version`). Сборка модуля токенов не нужна. Скрипт переписывает блок происхождения выше. Проверьте
`git status local-dev` и закоммитьте результат. Архив весит около 5,5 МБ, а каждая новая версия добавляет столько же
в историю репозитория, поэтому обновляйте файлы только когда меняется протокол плагина, версия `uikit-compose` или
состав компонентов.

### Первый preview для нового Core

Соберите совместимый архив, как описано в разделе [«Обновление файлов»](#обновление-файлов).
При ручной публикации через `publish-preview-plugin.sh` сначала зарегистрируйте мету администратором.
Возьмите `api-meta.json` и координаты `coreRelease` из пересобранного ZIP. Задайте `DSBUILDER_API_URL` для входа и импорта.
Пример для Compose в канале `stable`. Подставьте координаты из вашего архива.

```bash
export DSBUILDER_API_URL=http://localhost:8080
dsbuilder auth login
dsbuilder components import-api --from ./api-meta.json --platform compose \
  --library-id uikit-compose --core-version 0.57.0 --channel stable --apply
./publish-preview-plugin.sh --platform compose --channel stable --from ./preview-compose-plugin.zip
```

Для Web передайте `--platform react` и координаты Web Core. Канал при импорте и публикации должен совпадать.
С сессией администратора можно вместо двух вызовов выполнить `dsbuilder preview-plugin publish`
напрямую с `--apply`, указав архив, платформу, канал и API URL.

Сценарии читают каналы из запущенного контейнера backend. Для каждой платформы приоритет имеет
`DS_COMPOSE_SEED_CORE_CHANNEL` или `DS_WEB_SEED_CORE_CHANNEL`, затем соответствующая переменная
`DSBUILDER_COMPOSE_CORE_CHANNEL` или `DSBUILDER_WEB_CORE_CHANNEL`. По умолчанию используется `dev`.
Регистрация и публикация используют одну локальную копию ZIP каждой платформы, в том числе при передаче URL.

До запуска клиента установка регистрирует оба Core. Для пользовательских архивов и отдельной метаинформации
Web действуют те же требования к библиотекам — `uikit-compose` для Compose и `plasma-new-hope` для Web.
Для полной установки оставьте `DSBUILDER_WEB_CORE_LIBRARY` пустой или укажите `plasma-new-hope`.
С другой библиотекой сервер не сможет подобрать Web Core при создании ДС.

Флаги `--skip-plugin` и `-SkipPlugin` отключают только
публикацию превью и связанную с ней привязку демонстрационной ДС. Архив Compose и CLI нужны и в этом режиме.
При ошибке импорта проверьте канал и причину в журнале, исправьте источник и повторите установку без сброса данных.
Если после регистрации не удалось опубликовать комплектный плагин, ДС можно создать без превью.
При отдельном запуске демо-импорта Compose Core из его ZIP должен быть уже зарегистрирован.

В `setup-local.sh` переменная `DSBUILDER_GATEWAY_URL` задаёт адрес шлюза для импорта и публикации.
Указывайте шлюз того же локального контура, например при смене порта или использовании прокси.
Скрипт читает каналы из локального контейнера `backend`. Если указать шлюз другого контура,
импорт уйдёт туда с локальными каналами, а локальная ДС останется без нужных релизов.

Для входа локального
администратора используется `DSBUILDER_PROJECT_CLIENT_ID` (по умолчанию `dsbuilder-api`).
`DSBUILDER_CLIENT_ID` и `DSBUILDER_CLIENT_SECRET` задают учётную запись публикации.

### Web-плагин

Web-плагин живёт в репозитории plasma (`packages/sdds-preview-web-plugin`). Архив собирается там:

```bash
cd packages/sdds-preview-web-plugin && npm run package   # в клоне plasma
```

Команда собирает плагин, записывает в его `preview-plugin.json` коммит plasma (`commit`), ID сборки (`version`), координаты `coreRelease`, `plasmaNewHopeVersion` и `apiMetaSha256`, пишет `archive/preview-web-plugin.zip` в каталоге пакета и печатает
блок происхождения. Она отказывается работать, если в пакете плагина или в пакетах plasma из его бандла есть
незакоммиченные изменения. Скопируйте архив в `web-preview/preview-web-plugin.zip` и замените напечатанным блоком
`web-provenance` выше. Обновляйте архив, когда меняются story, мета, разрешение payload или ядро. Для работы над самим
плагином архив пересобирать не нужно: запустите его в plasma (`npm run build && npm run preview` в пакете) и задайте
клиенту `VITE_WEB_PREVIEW_PLUGIN_URL=http://localhost:3011/`.

Чтобы загрузить только черновик без публикации версии ДС, передайте `--skip-publish`.
Например, для существующей ДС: `./seed-local-design-system.sh --name "Test DS" --package /path/to/components --theme-package '' --skip-publish`.
Пустой `--theme-package` сохраняет существующие значения темы; выбранный Compose Core скрипт не меняет.

## Согласование пакета с Core

Текущие конфигурации адаптированы к Core из Android PR #978. Изменения и ограничения
описаны в [design-system/CORE_COMPATIBILITY.md](design-system/CORE_COMPATIBILITY.md);
исходные значения неподдерживаемых overrides сохранены отдельно.

## Проверка актуальности Compose-сида

`design-system/compose-seed-manifest.json` закрепляет единственный целевой Core,
исходные архивы и коммиты, файл адаптации и итоговые контрольные суммы.
`design-system/upstream/` содержит подтверждённые исходные архивы для проверки без сети.
Устаревшее поле `version` из `components/meta.json` не определяет версию пакета.

```bash
python3 local-dev/validate_compose_seed.py --check
python3 -m unittest discover -s local-dev -p 'test_compose_seed.py' -v
python3 local-dev/validate_compose_seed.py --check-upstream
./check-compose-seed.sh --full
```

Быстрая проверка воспроизводит цепочку «архив → явные операции адаптации → итоговый сид»,
проверяет хеши, покрытие Core и составляет матрицу всех объявленных привязок вариаций.
Исключения покрытия — только компоненты без конфигураций с причинами. Новые пропуски
и устаревшие исключения требуют явного пересмотра. Они не подавляют ошибки импорта.

`--check-upstream` читает настроенную ветку `plasma-android`, фиксирует её коммит
и сравнивает версии темы, компонентов и Core. Различие версий и недоступность источника
дают ненулевой код завершения с разными причинами. Данные не обновляются автоматически.

Полный прогон требует Docker, JDK 17, Node.js, зависимости `js/apps/client` и Chromium
(`npx playwright install chromium` в каталоге клиента), Android SDK для генератора
и доступ к закреплённым исходникам/зависимостям. Он использует отдельный проект Docker
Compose, тома, порты и рабочую копию генератора. Обычный локальный контур не переиспользуется.
Публикуется настоящий ZIP; браузер получает адрес через API тестовой ДС.
Любое предупреждение плагина пока считается ошибкой, включая `success` с `unknown_icon`.
Проверяются конфигурации, все Android-значения темы, генерация и компиляция Kotlin,
а затем  комбинации превью. Отсутствие зависимости не считается успешным пропуском.

Отчёты JSON/Markdown, матрица и диагностика по умолчанию находятся
в `.agent-workflow/validate-compose-seed/reports/`; `--report-dir` меняет каталог.
Статус `not-run` означает, что предыдущая ошибка не позволила выполнить этап.
После выполнения удаляются только контейнеры и тома текущего тестового проекта.

Для обновления сначала явно пересмотрите целевой Core, операции
`legacy-core-overrides.json` и исключения покрытия. Координаты `historicalCore`
в файле адаптаций описывают происхождение прежних операций, а не второй целевой Core.
Затем запустите `refresh-local-dev-assets.sh --plasma-android …
--theme-converter-commit <точный-коммит>`. Сценарий собирает кандидата во временном
каталоге, повторно применяет операции с проверкой исходных значений и останавливается
при неприменимой правке. Рабочий набор сохраняется при неудаче; неизвестные поля
не отбрасываются автоматически. Изменения ресурсов, манифеста и правок рассматриваются
в одном PR. Существующие пользовательские ДС автоматически не мигрируют.

Список исключений темы в `design-system/theme-placeholder-exceptions.json` пуст.
Все 144 отключённых градиента-заглушки сверяются с исходной темой в режимах
`dark` и `light` по тем же правилам, что и остальные Android-токены.

Обратное чтение учитывает штатную нормализацию кодека: общий native-тип `value`
уточняется по Core, числовые `float`/`integer` сравниваются по значению, а повтор
одного набора состояний использует последнее объявленное значение. Вложенные
`view` и привязки предков включаются в проверку; неизвестные/потерянные данные
этой нормализацией не подавляются.

### Compose-стили в новых дизайн-системах

Новая ДС автоматически получает Web-стили и адаптированные Compose-стили `sdds_serv`
(текущий набор: 144 конфигурации для 74 типов). После создания темы Compose доступен
без `seed-local-design-system.sh`. Начальные значения темы и выбранный цветовой профиль
сохраняют штатное поведение. Стили входят в базовое состояние и не появляются как
пользовательские изменения. Ранее созданные ДС автоматически не заполняются.

При создании ДС бэкенд выбирает последний совместимый зарегистрированный релиз `uikit-compose` канала
`DS_COMPOSE_SEED_CORE_CHANNEL` по времени регистрации и закрепляет его в базовой версии и черновике.
Для локальной установки и dev задайте `dev`, для промышленного контура — `stable`.
При несовместимости сервер автоматически проверяет предыдущие релизы того же канала.
Пустой канал даёт 409 `COMPOSE_SEED_CORE_UNAVAILABLE`, исчерпанный канал — 422 `COMPOSE_SEED_NO_COMPATIBLE_CORE`, несовместимый явно указанный Core — 422 `COMPOSE_SEED_CORE_INCOMPATIBLE`, а дефект стартового пакета — 422 `COMPOSE_SEED_INVALID`.
При отказе создание полностью откатывается.

Backend читает включённый в JAR ресурс `compose-component-seeds.json`, а не файлы
из `local-dev` во время запроса. Для обновления производного ресурса и тестового
запроса импорта Core используется настоящий Kotlin-кодек CLI:

```bash
python3 local-dev/update_backend_compose_seed.py
```

`refresh-local-dev-assets.sh` также выполняет этот шаг в подготовленном временном
каталоге перед проверкой и заменой ресурсов. Файловая проверка сверяет хеш ресурса,
координаты Core и все хеши входных файлов. JVM-тест `ComposeSeedResourceTest` во
`frontend-kt/feature-components` доказывает побайтовую воспроизводимость кодеком.
Полный прогон сначала создаёт отдельную ДС и штатную тему, проверяет автоматический
сид и всю матрицу настоящего превью без ручной загрузки стилей и значений темы,
затем отдельно проверяет существующий сценарий импорта.

## Проверка стартовых наборов Compose и Web

В PR и при push в `dev` и `master` процесс **Validate design system seeds** запускает только
быстрые проверки затронутых платформ. Общие входы и недоступное сравнение включают обе.
Изменение графа Gradle само по себе не запускает проверку сидов. Список входов хранится
в `tools/verification/seed_paths.py`. Вне списка остаются план и итоговый статус
`Compose seed validation`, имя которого сохранено для правил веток.

Из корня репозитория можно проверить файлы без Docker и браузера.

```bash
python3 local-dev/validate_compose_seed.py --check
python3 local-dev/validate_web_seed.py
```

Каждую ночь в 00:17 UTC обе платформы проходят независимые сквозные проверки на одном
коммите `dev`. По понедельникам в 06:17 UTC отдельно проверяются версии источников Compose.
Для локального полного прогона нужны Docker Compose, JDK, Node.js 22.20, npm и доступ к
зависимостям. Выберите нужную команду после установки зависимостей.

```bash
(cd js/apps/client && npm ci && npx playwright install chromium)
(cd js/cli && npm ci)
./check-compose-seed.sh --full
./check-web-seed.sh --full
```

В отчётах `.agent-workflow/validate-{compose,web}-seed/reports/` отдельно показаны
чтение данных, генерация со сборкой и проверка превью в Chromium. Web проверяет все
оформления при экспорте и первое стартовое оформление каждого компонента в браузере.

Перед слиянием кандидата в `master` запустите в GitHub Actions **Validate design system seeds**
через **Run workflow** на ветке кандидата с параметром `both`. Проверьте успех обеих полных
задач и совпадение SHA с текущей вершиной ветки. После новых коммитов повторите запуск.
Варианты `web` и `compose` предназначены для диагностики одной платформы.
