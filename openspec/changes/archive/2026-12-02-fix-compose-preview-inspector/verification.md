# Проверка реализации — 2026-11-30

Ветка `fix/compose-preview-components` в обоих репозиториях. Проверки выполнены до публикации PR.

## Выполнено

- DS Builder FAST и FULL прошли: `/tmp/compose-fix-fast-last.log`, `/tmp/compose-fix-full-last.log`.
- Полный клиентский suite: 191 файл, 1798 тестов; дополнительные тесты сессии, enum и наследования также прошли.
- SDK/plugin JVM, Spotless и тесты генератора прошли: `/tmp/compose-fix-kotlin-last.log`, `/tmp/compose-fix-generator-final.log`, `/tmp/compose-fix-select-last-format.log`.
- Production Wasm gallery до повторных замечаний: 79 компонентов, 0 issues, BUILD SUCCESSFUL (`/tmp/compose-fix-gallery-last.log`).
- Три независимых чтения изменений: блокирующих замечаний нет.
- Снимки находятся в `plasma-android/.worktrees/fix-compose-preview-components/integration-core/preview-compose-plugin/build/browser-test/gallery/`.
- Вручную просмотрены снимки ratio Image 1/2, FormItem title none/top, NavigationBar shadow off/on, Select первого открытия и закрытия снаружи, Carousel inner start/end и outer с прозрачным стилем, Overlay light/dark. Тень выходит за границы NavigationBar и не обрезается.
- В клиенте вручную подтверждены Checkbox state, RadioBox checked, Switch active; TextField ввод при выбранном только Size=M и сохранение формы при label outer/required start.
- `SelectItem.itemType`: enum определяет одиночный Single или множественный Multiple выбор; в инспектор добавлена подсказка. Switch `enabled` отвечает за доступность; положение отражает отдельный `active`.
- Локальный Compose ZIP обновлён до `local-eff481e0f030`; исходная ревизия и незакоммиченные изменения честно указаны в README. SHA метаданных совпадает с зарегистрированным `uikit-compose:0.57.0`, повторный импорт не нужен.

## Повторные замечания пользователя

- Enum-поля используют общий стиль селектов вариаций. Проверено на реальных полях File и Carousel.
- ListItem воспроизведён при Size=M + View=default в list-item-tight: API сохранял значение, но кеш оставлял старую модель, так как содержимое вторичной конфигурации не входило в сравнение. Исправление учитывает все конфигурации. Все четыре конфигурации прошли выбор и повторное открытие при Size=M + View=default. Тестовые значения восстановлены; пользовательский XL override сохранён.
- У Loader найдено сохранённое пересечение CircularProgressBar Size=L + View=gradient с цветом #213E7D. Градиентный токен темы исправен; пользователь разрешил убрать переопределение. После восстановления в клиенте виден зелёно-бирюзовый градиент.
- У file-circular-progress было сохранено Progress placement=Outer. По ответу пользователя восстановлен Inner; в клиенте при Is loading=on виден стилизованный круговой прогресс.
- Carousel outer в настоящем клиенте теперь использует icon-button.s.pilled.clear, inner — secondary. Исправлен порядок применения корневых инвариантов и выбранных вариаций.
- На широком inner Carousel выявлен отдельный дефект: last.offset676 + pageSize230 = viewportEnd906, но canScrollForward=true. Добавлена проверка геометрии. Дополнительно контрол подписан на currentPageOffsetFraction, потому что PageInfo.offset мутирует без новой ссылки layoutInfo. Чистый Wasm-тест и native-проверка итогового архива прошли: правый контрол исчезает на конце и появляется после прокрутки назад.
- Повторно прошли 1800 клиентских тестов (191 файл), FAST и FULL: /tmp/compose-feedback-alltests.log, /tmp/compose-feedback-fast3.log, /tmp/compose-feedback-full-final.log.
- Свежие ревью, включая геометрию и подписку Carousel на scroll offset, не нашли блокирующих замечаний.

## Не закрыто

- Новые замечания закрыты: чистый Carousel regression 906.5px DPR=2 без индикатора прошёл (/tmp/compose-feedback-observer-browser.log); конечный архив подключён к localhost:8081, оба края native Carousel проверены без диагностики.
- Полная исходная ручная матрица всех enum, TextArea и всех теней всё ещё не выполнена. OpenSpec остаётся открытым.
- Пользователь запросил commit, push и два PR без соавторства. Полная ручная матрица остаётся ограничением; Change не архивирован.

## Уточнение XL в дефолтной конфигурации

Пользователь подтвердил остальные исправления. Для list-item-normal SizeXL обнаружено сохранённое переопределение disclosureIcon у XL+Viewdefault: disclosure.right.fill.24 перекрывало chat.fill.24 размера. По прямому ответу пользователя переопределение сброшено через API; прочие свойства и конфигурации сохранены. Экспорт после записи подтверждает наследование chat.fill.24, а в native клиенте при SizeXL видна ChatFill. Правки кода для этого исправления данных не потребовались.

## Подготовка PR

- Изменения перенесены на актуальные `origin/dev` (DS Builder) и `origin/develop` (plasma-android).
- Конфликт InspectorPropertyRow разрешён сохранением upstream Map контролов и добавлением enum-select перед ним.
- Повторно прошли FAST, полный клиентский suite (193 файла, 1829 тестов), SDK/plugin JVM и Spotless.
- Свежее независимое review обоих diff после rebase: blocking findings отсутствуют.
- Повторный FULL на `origin/dev` прошёл: `/tmp/compose-pr-full.log`.

## Замечания PR #203 — 2026-12-01

- В ZIP исправлена только версия manifest: `local-eff481e0f030` → `eff481e0f030`. Остальные файлы побайтово неизменны; SHA-256 архива в README обновлён на `27bada59b3f108285724bf13bccdfd92e6962a256de519fa341752776e4d563e`.
- Базовая `alpha` инвариантов и свойств стиля включена в `getMeta`. Два теста подтверждают замену модели при изменении только alpha вторичной конфигурации.
- `loadOptions` асинхронна: ошибка построения URL отклоняет Promise и обрабатывается существующим fallback. Тест относительного `/preview` подтверждает, что hook не падает и сохраняет текстовый ввод.
- Три новые регрессии упали до исправлений (`/tmp/compose-review-red.log`) и прошли после (`/tmp/compose-review-green.log`). Полный клиентский suite: 193 файла,1832 теста (`/tmp/compose-review-client.log`); FAST прошёл (`/tmp/compose-review-fast.log`).
- Штатная публикация в локальный backend недоступна (`/tmp/compose-review-publish.log`). Фактический bundled ZIP вместо этого проверен настоящими `PluginArchiveReader` и `PluginManifestParser`: временный JVM smoke-тест + 9 тестов парсера прошли (`/tmp/compose-review-parser.log`). Проверка запускалась через временный Gradle init script без изменения backend-исходников.
- Свежее независимое review diff: blocking findings отсутствуют.
- FULL прошёл (`/tmp/compose-review-full.log`); первоначальные ограничения полной ручной матрицы сохраняются.
