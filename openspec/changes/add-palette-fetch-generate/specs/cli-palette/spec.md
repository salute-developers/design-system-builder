## ADDED Requirements

### Requirement: Команда palette fetch

CLI SHALL предоставлять `dsbuilder palette fetch`, который загружает палитру дизайн-системы и пишет её в
`.sdds/palette/colors.json`. Команда SHALL принимать те же опции контекста, адреса API и ключа, что `theme fetch`
(`--design-system`, `--api-key`, `--destination`), и необязательный `--tenant <имя, alias или id>`. Выбор
учётных данных и граница чтения версии SHALL быть такими же, как у `theme fetch`. Анонимное чтение публичной ДС
SHALL работать только в режиме темы: общий каталог базовой палитры закрыт для чтения без входа.
Use case SHALL принимать необязательную границу чтения (`readContext`), уже выбранную предыдущим шагом составной
команды, и использовать её во всех чтениях ДС (`tenants`, палитра темы) вместо повторного выбора. Базовая палитра
SHALL читаться из общего каталога без границы: каталог не версионируется и не привязан к ДС.

#### Scenario: Загрузка в локальный проект

- **WHEN** разработчик запускает `dsbuilder palette fetch` в проекте с `.sdds/config.json`
- **THEN** CLI MUST записать `.sdds/palette/colors.json`, создав каталог `.sdds/palette` при его отсутствии
- **THEN** вывод MUST содержать источник палитры (`base` или имя темы), число групп и путь к файлу

#### Scenario: Загрузка без локального проекта

- **WHEN** разработчик запускает `dsbuilder palette fetch --design-system <ссылка> --destination ./out`
- **THEN** CLI MUST записать `./out/.sdds/palette/colors.json` — в тот же `.sdds`, куда `theme fetch --destination ./out` пишет темы
- **THEN** CLI MUST создать `./out/.sdds/config.json` с проектом, дизайн-системой, типом учётных данных и платформами из контекста так же, как `theme fetch --destination`, чтобы `palette generate` в `./out` находил проект
- **WHEN** `./out/.sdds/config.json` уже есть и указывает на ту же дизайн-систему (например, его создал `theme fetch` в `ds fetch`)
- **THEN** CLI MUST использовать его без изменений
- **THEN** источник палитры MUST выбираться по его `palette.tenant` и alias тем так же, как при запуске внутри этого проекта
- **WHEN** `./out/.sdds/config.json` указывает на другой проект или дизайн-систему
- **THEN** CLI MUST завершиться ошибкой с путём к конфигу и MUST NOT записывать `colors.json`
- **WHEN** локального `.sdds/config.json` нет и `--destination` не передан
- **THEN** CLI MUST завершиться ошибкой до сетевых запросов
- **WHEN** `--destination` передан внутри проекта с локальным `.sdds/config.json`
- **THEN** CLI MUST завершиться той же ошибкой, что `theme fetch` в этом случае

#### Scenario: Граница из предыдущего шага

- **WHEN** use case получает `readContext`, выбранный загрузкой темы
- **THEN** чтения `tenants` и палитры темы MUST передавать эту границу и MUST NOT выбирать публикацию заново
- **THEN** базовая палитра MUST читаться из общего каталога без границы: каталог не версионируется

#### Scenario: Опубликованная версия

- **WHEN** контекст указывает на опубликованную версию ДС
- **THEN** чтения `tenants` и палитры темы MUST выполняться на границе этой версии, как у `theme fetch`
- **THEN** запрос каталога MUST NOT передавать `version`, `versionId` или границу и MUST NOT проверять заголовок `X-DS-Read-Context` ответа: каталог его не возвращает

#### Scenario: Ошибка чтения не портит файл

- **WHEN** запрос палитры завершился ошибкой или ответ не разбирается
- **THEN** CLI MUST вывести ошибку, завершиться с кодом 1 и MUST NOT изменять существующий `colors.json`

#### Scenario: Ошибка записи

- **WHEN** запись `colors.json` или каталога `.sdds/palette` завершилась ошибкой файловой системы
- **THEN** CLI MUST вывести понятную ошибку с путём и завершиться с кодом 1 без трассировки стека

### Requirement: Выбор источника палитры

Источник палитры SHALL определяться так: значение `--tenant`, иначе поле `palette.tenant` в `.sdds/config.json`,
иначе базовая палитра — общая палитра стенда из каталога целиком. Значение темы SHALL сопоставляться с темами ДС по `id`, затем по имени темы, затем по
`alias` из поля `tenants` локального конфига.

#### Scenario: Базовая палитра по умолчанию

- **WHEN** ни `--tenant`, ни `palette.tenant` не заданы
- **THEN** CLI MUST сначала прочитать `GET …/design-systems/{designSystemId}/tenants` на границе чтения, чтобы проверить, что ДС существует и доступна
- **THEN** CLI MUST прочитать `GET /api/projects/{projectId}/design-systems/catalog/palette` и записать базовую палитру
- **THEN** граница результата MUST быть границей чтения `tenants`

#### Scenario: Базовая палитра без входа

- **WHEN** выбраны анонимные учётные данные (публичная ДС без PAT и OAuth), а тема не задана
- **THEN** CLI MUST завершиться с кодом 1 ошибкой `Base palette requires sign-in: run dsbuilder auth login or pass --api-key` до сетевых запросов
- **THEN** CLI MUST NOT записывать `colors.json` и создавать `.sdds/config.json`
- **WHEN** выбраны анонимные учётные данные и задана тема
- **THEN** CLI MUST загрузить палитру темы, как `theme fetch` при анонимном чтении

#### Scenario: Базовая палитра для несуществующей ДС

- **WHEN** `--design-system` указывает на ДС, которой нет или к которой нет доступа
- **THEN** CLI MUST завершиться ошибкой чтения `tenants` и MUST NOT записывать `colors.json` и создавать `.sdds/config.json`

#### Scenario: Базовая палитра целиком

- **WHEN** в каталоге есть растяжка `general.gold`, на которую не ссылается ни один токен ДС
- **THEN** `colors.json` MUST содержать `base.gold` со всеми ступенями каталога
- **THEN** CLI MUST NOT читать для `colors.json` ручку `GET …/design-systems/{designSystemId}/palette`: она отдаёт только ступени, на которые ссылаются токены ДС, и остаётся источником `.sdds/tenants/palette.json`

#### Scenario: Тема из конфига

- **WHEN** в `.sdds/config.json` задано `"palette": { "tenant": "main" }`, а у темы `tenant-a` в `tenants` указан `alias = "main"`
- **THEN** CLI MUST прочитать `GET /api/projects/{projectId}/design-systems/{designSystemId}/tenants/tenant-a/palette` и записать палитру этой темы

#### Scenario: Флаг важнее конфига

- **WHEN** в конфиге задано `palette.tenant = "main"`, а разработчик передал `--tenant dark-brand`
- **THEN** CLI MUST использовать тему `dark-brand`

#### Scenario: Тема не найдена

- **WHEN** значение темы не совпадает ни с одним `id`, именем или `alias`
- **THEN** CLI MUST завершиться ошибкой с этим значением и списком имён доступных тем
- **THEN** CLI MUST NOT записывать `colors.json`

#### Scenario: У темы нет палитры

- **WHEN** сервер отвечает `404` на чтение палитры найденной темы (тема или публикация без снимка палитры)
- **THEN** CLI MUST завершиться ошибкой, которая называет тему и говорит, что у неё нет палитры, и предлагает убрать `palette.tenant` для базовой палитры
- **THEN** CLI MUST NOT подменять палитру темы базовой и MUST NOT записывать `colors.json`

### Requirement: Формат colors.json

`colors.json` SHALL быть JSON-объектом групп: `{ <группа>: { <растяжка>: { <ступень>: <цвет> } } }`. Ключ растяжки
SHALL быть её `shade` (`red`, `h0`), ключ ступени — строкой числа, цвет — значением ступени из ответа сервера без
преобразования. В файле ступени SHALL идти по убыванию, растяжки — в порядке растяжек шаблона из ответа сервера;
порядок перечисления ключей после разбора JSON или в сгенерированном коде не гарантируется.

#### Scenario: Базовая палитра

- **WHEN** базовая палитра содержит `general.red.500 = "#FF293E"` и `additional.h0.500 = "#FF4747"`
- **THEN** `colors.json` MUST быть `{ "base": { "red": { …, "500": "#FF293E", … }, "h0": { …, "500": "#FF4747", … } } }` с единственной группой `base`

#### Scenario: Все группы темы

- **WHEN** источник — тема с системными группами и пользовательской группой «Avatars»
- **THEN** верхние ключи MUST идти в порядке `neutral`, `accent`, `status`, `data`, `syntax`, затем `Avatars`
- **THEN** ключ системной группы MUST быть её `systemKey`, ключ пользовательской группы — её `label`

#### Scenario: Полный набор растяжек в каждой группе

- **WHEN** группа `accent` содержит только растяжку `general.green`, источник которой заменён на `additional.h190`, а в `neutral` растяжки `general.green` нет
- **THEN** каждая группа MUST содержать все растяжки копии шаблона темы
- **THEN** `accent.green` MUST содержать значения ступеней растяжки группы, включая правки ступеней
- **THEN** `neutral.green` и остальные растяжки групп MUST содержать значения копии шаблона темы
- **THEN** цвет `<группа>.<shade>.<ступень>` MUST совпадать с цветом, который сервер вычисляет для токена этой группы со ссылкой `[<type>.<shade>.<ступень>]`

#### Scenario: Конфликт ключей

- **WHEN** две растяжки разных типов имеют одинаковый `shade` или ключ пользовательской группы в точности (с учётом регистра) совпадает с ключом системной
- **THEN** CLI MUST завершиться ошибкой с указанием конфликтующих имён и MUST NOT записывать `colors.json`
- **WHEN** ключ группы или растяжки равен `__proto__`, `constructor` или `prototype`
- **THEN** CLI MUST завершиться ошибкой с этим именем и MUST NOT записывать `colors.json`

### Requirement: Поле palette в конфиге проекта

`.sdds/config.json` SHALL допускать необязательное поле `palette` с необязательной строкой `tenant`. Команды,
переписывающие конфиг, SHALL сохранять это поле без изменений. Поле не связано с `palettePath`: тот задаёт путь к
файлу раскрытия ссылок для генераторов тем.

#### Scenario: Конфиг переписывается другой командой

- **WHEN** в конфиге задано `"palette": { "tenant": "main" }` и разработчик запускает `theme fetch` или `theme alias set`
- **THEN** после команды поле `palette` MUST остаться прежним

#### Scenario: Поле отсутствует

- **WHEN** в конфиге нет поля `palette`
- **THEN** команды, переписывающие конфиг, MUST NOT добавлять его

### Requirement: Команда palette generate

CLI SHALL предоставлять `dsbuilder palette generate` с опциями `--platform`, `--output`, `--tool` и передачей
аргументов после `--`, который запрашивает у делегата платформы возможность `PALETTE` по общей
последовательности проверок платформенных команд.

#### Scenario: Генерация для React

- **WHEN** разработчик запускает `dsbuilder palette generate --platform react`
- **THEN** CLI MUST запустить web-генератор с возможностью `PALETTE`, передав `.sdds`, `--output` и аргументы после `--` без изменений

#### Scenario: Платформа без палитры

- **WHEN** разработчик запускает `dsbuilder palette generate --platform compose`
- **THEN** CLI MUST завершиться ошибкой с названием возможности и MUST NOT запускать процесс
