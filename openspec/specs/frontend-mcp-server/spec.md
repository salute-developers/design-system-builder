# frontend-mcp-server Specification

## Purpose
Общий Kotlin Multiplatform MCP-сервер с отдельными средствами запуска, локальным транспортом stdio и разрешением контекста проекта.

## Requirements

### Requirement: Общий Kotlin Multiplatform MCP server

`frontend-kt` SHALL содержать `:mcp-server-core`, использующий
`io.modelcontextprotocol:kotlin-sdk-server:0.10.0` и общий прикладной слой без зависимости `core-*`/`feature-*` от MCP
SDK types.

#### Scenario: MCP SDK изолирован presentation-слоем

- **WHEN** разработчик инспектирует импорты `core-*` и `feature-*`
- **THEN** эти модули MUST NOT импортировать `io.modelcontextprotocol.*`
- **THEN** mapping между MCP DTO и use-case command/result MUST находиться в `:mcp-server-core`

#### Scenario: MCP dependency graph компилируется для всех launcher

- **WHEN** Gradle компилирует `:mcp-server-core`
- **THEN** compilation MUST быть успешной для JVM, Node.js JS, macOS arm64 и macOS x64 с выбранной Kotlin toolchain

### Requirement: Два независимых launcher

Один MCP server SHALL запускаться отдельным Node.js executable `dsbuilder-mcp serve` и in-process CLI-командой
`dsbuilder mcp serve`.

#### Scenario: Node launcher запускается отдельно

- **WHEN** пользователь устанавливает npm package MCP без основного CLI
- **THEN** executable `dsbuilder-mcp serve` MUST запускать `:mcp-server-core`
- **THEN** executable MUST NOT требовать установленный `dsbuilder`

#### Scenario: CLI launcher не запускает Node subprocess

- **WHEN** пользователь запускает `dsbuilder mcp serve`
- **THEN** CLI MUST запустить `:mcp-server-core` внутри JVM/macOS процесса
- **THEN** CLI MUST NOT требовать Node.js или запускать `dsbuilder-mcp` как subprocess

#### Scenario: Launcher используют одинаковую runtime-конфигурацию

- **WHEN** любой launcher получает `--api-url` или `--workspace`
- **THEN** он MUST передать значения в общий server config
- **THEN** оба launcher MUST использовать общий `ApiUrlResolver`, `ContextResolver` и `CredentialProvider`

### Requirement: Локальный stdio transport

MCP SHALL работать локально через stdio и SHALL NOT открывать HTTP-порт. Отсутствие учётных данных не блокирует запуск и разрешённое публичное чтение по явному контексту.

#### Scenario: Stdout зарезервирован протоколом

- **WHEN** MCP server работает
- **THEN** stdout MUST содержать только MCP protocol messages
- **THEN** process logs и диагностика launcher MUST направляться в stderr
- **THEN** raw credentials MUST NOT выводиться ни в stdout, ни в stderr

#### Scenario: Server корректно завершает lifecycle

- **WHEN** stdin закрывается или процесс получает `SIGINT`/`SIGTERM`
- **THEN** server MUST закрыть MCP session, HTTP client и файловые ресурсы
- **THEN** штатное EOF stdin MUST завершить процесс с exit code `0`

#### Scenario: Credentials отсутствуют при запуске

- **WHEN** MCP запускается без PAT и пользовательской сессии
- **THEN** server MUST успешно ответить на `initialize` и `tools/list`
- **THEN** защищённый `tools/call`, включая каталоги и запись, MUST вернуть `AUTH_REQUIRED` без завершения сервера
- **THEN** разрешённое предметное чтение с явным контекстом MUST выполнить анонимный запрос и вернуть серверный результат
- **THEN** отсутствие предметного контекста MUST вернуть `CONTEXT_REQUIRED`, а не запускать каталог

### Requirement: Общий context resolution

MCP server SHALL получать project/design-system context только через общий `ContextResolver`, используемый CLI.

#### Scenario: Ближайшая project config разрешается общим source

- **WHEN** starting directory находится внутри дерева с родительской `.sdds/config.json`
- **THEN** MCP MUST получить context через тот же nearest-config `ContextSource`, что и CLI
- **THEN** MCP MUST NOT реализовывать отдельный поиск `.sdds`

#### Scenario: Явный workspace задает starting directory

- **WHEN** launcher получает `--workspace`
- **THEN** значение MUST только заменить starting directory общего resolver
- **THEN** приоритеты и доступные `ContextSource` MUST остаться одинаковыми для CLI и MCP

### Requirement: Начальный набор MCP tools

MCP SHALL сохранять существующие инструменты чтения и дополнять общий реестр инструментами редактирования токенов и компонентов. Оба средства запуска SHALL предоставлять одинаковые имена, схемы и семантику.

#### Scenario: design_system_get_context не раскрывает credential

- **WHEN** клиент вызывает design_system_get_context
- **THEN** результат MUST сохранить безопасный разрешённый контекст, API URL и доступные метаданные фактической версии
- **THEN** ключ проекта, access/refresh token и пароль MUST отсутствовать

#### Scenario: project_get_status проверяет backend

- **WHEN** клиент вызывает project_get_status
- **THEN** инструмент MUST сохранить общий сценарий проверки проекта/DS без выбора версии и разбора CLI

#### Scenario: Реестр первого этапа

- **WHEN** клиент вызывает tools/list любого launcher
- **THEN** набор чтения MUST включать design_system_get_context, project_get_status, design_system_versions_list, design_system_version_get, design_system_changes_list, tenants_list, tokens_list, token_get, token_values_get, token_groups_list, palette_get, components_list, component_get, component_styles_get, component_variations_get, component_properties_get, component_dependencies_get, component_configurations_list, component_config_get, component_tokens_get, documentation_publications_list, documentation_search, documentation_fetch, documentation_get_navigation, documentation_get_page, code_binding_search и code_binding_get
- **THEN** перечисленные инструменты чтения MUST оставаться read-only, а initialize/tools/list MUST работать без credentials и workspace

### Requirement: Стабильные MCP results и ошибки

MCP presentation SHALL отделять protocol errors от предметных tool errors и SHALL возвращать стабильные JSON-compatible
DTO независимо от CLI presentation.

#### Scenario: Предметная ошибка возвращается как tool result

- **WHEN** application возвращает `AUTH_REQUIRED`, `PROJECT_KEY_INVALID`, `FORBIDDEN`, `CONTEXT_NOT_FOUND` или
  `BACKEND_UNAVAILABLE`
- **THEN** handler MUST вернуть `CallToolResult` с `isError=true`
- **THEN** result MUST содержать стабильные `code`, `message` и optional `details`
- **THEN** result MUST NOT содержать stack trace или raw secret

#### Scenario: Невалидный protocol request

- **WHEN** MCP client вызывает неизвестный tool или передает аргументы, не соответствующие input schema
- **THEN** server MUST вернуть MCP/JSON-RPC protocol error
- **THEN** request MUST NOT достигнуть application use case

### Requirement: Backend authorization остается серверной ответственностью

MCP SHALL передавать выбранную авторизацию либо выполнять разрешённое анонимное чтение через единые API-маршруты. MCP MUST NOT вычислять локальные роли, публичность или области разрешений вместо сервера.

#### Scenario: Backend запрещает операцию

- **WHEN** DS Builder API возвращает `403`
- **THEN** MCP MUST вернуть `FORBIDDEN`
- **THEN** MCP MUST NOT скрывать или повторно разрешать операцию на основании локально вычисленной роли

#### Scenario: Локальный файл обрабатывается безопасно

- **WHEN** будущий инструмент изменяет локальный рабочий каталог
- **THEN** пути MUST оставаться внутри разрешенной рабочей директории
- **THEN** защита пути MUST считаться границей файловой системы, а не заменой серверных прав доступа

### Requirement: Отдельная npm-поставка

`:mcp-node` SHALL собирать устанавливаемый npm package с executable `dsbuilder-mcp`.

#### Scenario: Упакованный executable запускается вне Gradle build directory

- **WHEN** CI выполняет `npm pack`, устанавливает полученный tarball во временную директорию и запускает его bin
- **THEN** `dsbuilder-mcp --help`, `dsbuilder-mcp auth --help` и `dsbuilder-mcp serve` MUST запускаться без Gradle
- **THEN** package MUST содержать shebang launcher, Kotlin/JS distribution, README и license

### Requirement: Headless MCP context per call

MCP server SHALL запускаться без `.sdds` и `--workspace`, а project-scoped tools SHALL принимать optional `designSystem` URI и разрешать контекст независимо для каждого вызова.

#### Scenario: Headless startup

- **WHEN** MCP server запущен без workspace и без credential
- **THEN** `initialize` и `tools/list` MUST завершиться успешно
- **THEN** project-scoped tool без ссылки MUST вернуть структурированный `CONTEXT_REQUIRED`

#### Scenario: Два чата используют один server

- **WHEN** параллельные вызовы передают ссылки на разные дизайн-системы
- **THEN** каждый вызов MUST использовать только свой resolved context
- **THEN** один вызов MUST NOT менять контекст другого или последующих вызовов

#### Scenario: Агент передаёт ссылку из чата

- **WHEN** MCP client вызывает project-scoped tool с `designSystem` URI
- **THEN** tool MUST передать URI общему context resolver
- **THEN** ответ MUST содержать фактически использованный контекст или явную ошибку его разрешения

### Requirement: MCP контекст и credential не смешиваются

MCP presentation SHALL описывать `designSystem` как выбор ресурса, а авторизацию — как отдельную runtime policy; URI MUST NOT интерпретироваться как API URL или credential.

#### Scenario: Проекция конфигурации компонента использует один runtime

- **WHEN** `component_config_get` запрашивает `token-references` для локального контекста
- **THEN** прикладной сценарий MUST разрешить runtime один раз и использовать его для чтения конфигурации и каталога токенов
- **THEN** MCP MUST передать параметры сценария и сериализовать результат без собственной оркестрации двух чтений

#### Scenario: Неверная ссылка

- **WHEN** tool получает некорректный `designSystem` URI
- **THEN** он MUST вернуть `INVALID_CONTEXT`
- **THEN** он MUST NOT переключаться на локальную `.sdds` или другой actor

### Requirement: MCP documentation read tools

MCP SHALL использовать существующие gateway-маршруты документации и серверные проекции. Разрешение точного publicationId отдельным HTTP-запросом SHALL быть допустимо без локальных предметных вычислений.

#### Scenario: Documentation search returns structured results

- **WHEN** документационный поиск получает query, subjects[], limit, cursor и селектор публикации
- **THEN** subjects MUST передаваться повторяющимися subject без изменения текущей возможности бэкенда
- **THEN** результат MUST сохранять фрагменты, привязки, subjects, kbUrl и числовой nextCursor
- **THEN** MCP MUST читать фактический publicationId из заголовка и передавать его с исходными фильтрами для продолжения

#### Scenario: Documentation fetch reads knowledge chunk

- **WHEN** documentation_fetch получает kbUrl
- **THEN** MCP MUST запросить существующий kb/fetch с detail=compact
- **THEN** markdown и метаданные MUST сохраниться, searchText MUST отсутствовать, публикация MUST определяться kbUrl

#### Scenario: Documentation navigation and pages read active publication

- **WHEN** documentation_get_navigation либо documentation_get_page получает точные version/platform без publicationId
- **THEN** MCP MUST разрешить ID через publications/active и вызвать существующий ID-маршрут
- **WHEN** publicationId задан явно
- **THEN** предварительное разрешение active MUST NOT требоваться
- **THEN** 401/403/503 MUST сохранить AUTH_REQUIRED/FORBIDDEN/BACKEND_UNAVAILABLE вместо PUBLICATION_NOT_FOUND

#### Scenario: Documentation read requires an exact version selection

- **WHEN** publicationId отсутствует, а аргументы/контекст не определяют точные version/platform
- **THEN** MCP MUST вернуть AMBIGUOUS_CONTEXT без latest, 0.0.0 или платформы по умолчанию
- **WHEN** запрошен draft
- **THEN** MCP MUST вернуть INVALID_QUERY
- **WHEN** publicationId задан явно
- **THEN** унаследованные version/platform MUST NOT препятствовать его чтению, но явно несовместимые параметры MUST быть отклонены

### Requirement: MCP code binding read tools

MCP SHALL читать опубликованные CodeBinding через существующие ID-маршруты с явным запросом серверных проекций. Они MUST NOT представляться авторитетной конфигурационной моделью.

#### Scenario: Code binding search filters by subject and kind

- **WHEN** переданы subject, kind, name, limit, cursor и селектор публикации
- **THEN** MCP MUST передать существующие фильтры, сохранить подстрочную семантику name и явно запросить detail=summary
- **THEN** результат MUST содержать компактные ID, subjects, kinds, names, platforms и nextCursor

#### Scenario: Code binding get resolves an exact reference

- **WHEN** передан bindingId
- **THEN** результат MUST содержать выбранную привязку либо NOT_FOUND с сохранением категорий доступа и недоступности

#### Scenario: Component binding get returns bounded response detail

- **WHEN** detail и variationNames отсутствуют в вызове tool
- **THEN** MCP MUST явно передать detail=summary и получить оформления, оси, defaults и counts без развёрнутых вариаций/styleApi
- **WHEN** variationNames задан без detail
- **THEN** MCP MUST передать detail=variations
- **WHEN** явно передан detail=summary вместе с variationNames
- **THEN** tool MUST вернуть INVALID_ARGUMENT
- **WHEN** detail=full
- **THEN** результат MUST сохранить полный опубликованный payload после серверной фильтрации

#### Scenario: Component binding get filters opaque appearance and variation names

- **WHEN** заданы appearanceNames или variationNames
- **THEN** MCP MUST передать точные имена серверу без локальной фильтрации или интерпретации как осей

#### Scenario: Tool descriptions route published code variation queries

- **WHEN** агент ищет опубликованные варианты кода
- **THEN** описания MUST направлять его к code_binding_search и code_binding_get
- **THEN** components_list и component_variations_get MUST обозначать данные как модель конфигурации

#### Scenario: Code bindings are not authoritative system model

- **WHEN** сервер доказал соответствие привязки модели
- **THEN** componentId SHALL передаваться для продолжения через component_config_get
- **WHEN** соответствие не доказано
- **THEN** поле MUST отсутствовать без сопоставления по похожему имени

### Requirement: MCP token read tools

MCP SHALL читать авторитетные токены через API модели, передавать версии, фильтры и пагинацию серверу и преобразовывать HTTP-метаданные в структурированный результат.

#### Scenario: Token list reads system tokens

- **WHEN** tokens_list получает type, name либо query, groupId, limit, cursor и version
- **THEN** MCP MUST передать фильтры серверу, явно запросить limit по умолчанию 50 и вернуть items/nextCursor с ID, именами, типами, displayName и description
- **THEN** точный name и limit MUST NOT вычисляться локально после получения полного массива
- **THEN** name и query вместе MUST быть отклонены
- **THEN** список MUST NOT восстанавливаться из документации

#### Scenario: Token get reads one system token

- **WHEN** token_get получает tokenId и необязательный version
- **THEN** MCP MUST вернуть авторитетный DTO и фактический контекст из HTTP-метаданных, сохраняя доступные ссылки и ревизии

#### Scenario: Token values get reads resolved values

- **WHEN** token_values_get получает tokenId и необязательные tenantId, mode, platform и version
- **THEN** MCP MUST передать фильтры серверу и сохранить метаданные исходных, ссылочных и разрешённых значений, которые предоставляет API
- **THEN** отсутствие фильтров MUST NOT выбирать tenant/platform/mode неявно
- **THEN** platform MUST остаться web/android/ios

### Requirement: MCP component read tools

MCP SHALL читать авторитетную модель выбранной версии через общие серверные операции без локальной сборки конфигурации или обхода каталога токенов. Списки, чтение меты component_get и адресация вариаций по appearanceId SHALL сохранить правила первого Change.

#### Scenario: Component list reads system components

- **WHEN** переданы name либо query, platform, limit, cursor или version
- **THEN** фильтры MUST выполняться сервером, а MCP MUST явно передавать limit=50 по умолчанию
- **THEN** список MUST NOT восстанавливаться из документации или обрезаться локально
- **THEN** name и query вместе MUST быть отклонены

#### Scenario: Component config get reads authoritative config

- **WHEN** component_config_get получает appearanceId и selectedValueIds
- **THEN** MCP MUST вызвать серверное чтение итоговых параметров одной предметной операцией без локального расчёта приоритетов
- **THEN** результат MUST сохранить значения свойств, tokenId и ID/технические редакции записей-источников
- **THEN** subject/name и projection MUST NOT заменять appearanceId в новой схеме tool

#### Scenario: Мета компонента без выбора конфигурации

- **WHEN** component_get получает componentId
- **THEN** MCP MUST читать метаданные через GET /design-systems/{designSystemId}/components/{id} без выбора конкретной конфигурации; системная граница ограничивает принадлежность компонента и выбирает описание из закреплённого Core
- **THEN** оба режима MUST использовать явно выбранную ДС и селектор из URI/контекста либо явного аргумента version, а не закрытый общий каталог
- **THEN** публичное чтение MUST использовать ДС из пути и опубликованную границу для проверки связи компонента; описание MUST соответствовать закреплённому Core публикации, а не актуальному каталогу

#### Scenario: Component styles and variations read model details

- **WHEN** component_styles_get получает componentId и необязательный version
- **THEN** результат MUST сохранить стабильные ID и поддержку name/limit/cursor по правилам первого Change
- **WHEN** component_variations_get получает appearanceId и необязательный version
- **THEN** MCP MUST сохранить чтение осей конкретной конфигурации и стабильные appearanceId и variationId по правилам первого Change

#### Scenario: Вариации конкретной конфигурации

- **WHEN** component_variations_get получает appearanceId и необязательный version
- **THEN** MCP MUST сохранить чтение GET /appearances/{id}/variations, существующие values/defaultStyleId и серверный контекст выбранной границы
- **THEN** схема и результат MUST NOT требовать нового include=values,defaults, componentId вместо appearanceId или локальной сборки конфигурации

#### Scenario: Аргументы и версия вариаций

- **WHEN** appearanceId отсутствует либо вместо него передан componentId
- **THEN** MCP MUST вернуть INVALID_QUERY
- **WHEN** version задан явно
- **THEN** он MUST перекрыть версию URI/контекста; без выбора MCP MUST сохранить отсутствие селектора для серверного выбора черновика при проектном доступе либо последней публикации при публичном
- **THEN** NOT_FOUND MUST NOT превращаться в чтение draft

#### Scenario: Ограниченное чтение оформлений

- **WHEN** component_styles_get получает name, limit или cursor
- **THEN** MCP MUST передать их серверу и вернуть серверный nextCursor, используя limit=50 по умолчанию

### Requirement: MCP read tool safety and errors

Инструменты чтения SHALL сохранять существующие правила безопасности и диагностики при добавлении инструментов мутаций.

#### Scenario: Read tools do not expose credentials
- **WHEN** инструмент чтения возвращает успех или ошибку
- **THEN** результат MUST NOT содержать ключи проекта, access/refresh token, пароль или заголовки авторизации

#### Scenario: Backend and validation failures map to stable errors
- **WHEN** инструмент чтения получает неверный ввод или серверный отказ доступа, недоступности либо отсутствия ресурса
- **THEN** MCP MUST вернуть структурированную ошибку с существующим стабильным кодом INVALID_ARGUMENT, INVALID_QUERY, AUTH_REQUIRED, FORBIDDEN, NOT_FOUND, PUBLICATION_NOT_FOUND, BACKEND_UNAVAILABLE или CONTEXT_NOT_FOUND
- **THEN** результат MUST NOT содержать трассировку стека

#### Scenario: Expanded tools stay read-only
- **WHEN** клиент вызывает существующий инструмент чтения токенов или компонентов
- **THEN** он MUST NOT выполнять мутации
- **THEN** операции записи MUST предоставляться отдельными инструментами с явными именами и схемами

### Requirement: MCP использует env локального проекта

Оба MCP launcher SHALL использовать общий project-scoped env источник для локального context. Они SHALL сохранять тот же приоритет аргумента, env процесса и `.env` проекта, что и CLI, и SHALL разрешать credential отдельно для каждого вызова tool.

#### Scenario: Ключ найден в `.env` workspace

- **WHEN** MCP запущен с `--workspace /repo` и `/repo/.sdds/config.json` задаёт `credential.name = "DSB_DEV_PAT"`
- **WHEN** env процесса не содержит `DSB_DEV_PAT`, а `/repo/.env` содержит его
- **THEN** backend request MUST использовать `Authorization: Bearer <PAT>`
- **THEN** MCP result MUST NOT содержать значение key

#### Scenario: Env процесса перекрывает `.env`

- **WHEN** env процесса и проектный `.env` содержат `DSB_DEV_PAT`
- **THEN** MCP MUST использовать значение env процесса

#### Scenario: Явный designSystem не наследует локальный secret

- **WHEN** MCP tool получает явный `designSystem` URI
- **THEN** MCP MUST NOT читать PAT или API URL из локального `.env` сервера
- **THEN** MCP MUST использовать auto с приоритетом DSBUILDER_API_KEY процесса над OAuth-сессией, без чтения .env workspace

#### Scenario: Нет ключа при auto policy

- **WHEN** env процесса и проектный `.env` не содержат PAT
- **WHEN** context выбирает auto credential policy
- **THEN** MCP MUST сохранить существующий fallback на user session

#### Scenario: Один server обслуживает повторные вызовы

- **WHEN** содержимое проектного `.env` изменилось между двумя вызовами MCP tool
- **THEN** следующий вызов MUST разрешить новый снимок env проекта
- **THEN** предыдущий вызов MUST использовать один согласованный снимок значений

### Requirement: Простое обнаружение версий и предметных данных

MCP SHALL предоставлять design_system_versions_list, design_system_version_get, design_system_changes_list, tenants_list, token_groups_list и palette_get через существующие серверные операции.

#### Scenario: Фильтры и продолжение

- **WHEN** вызывается новый списковый инструмент
- **THEN** MCP MUST передать limit=50 при отсутствии аргумента, фильтры и cursor серверу, а не обходить полный каталог
- **THEN** version_get MUST использовать точный серверный фильтр номера, метаданные UUID либо существующие метаданные черновика

#### Scenario: Приоритет версии

- **WHEN** аргумент version задан явно
- **THEN** он MUST перекрыть версию контекста
- **WHEN** выбор отсутствует
- **THEN** клиент MUST передать отсутствие выбора серверу: проектное чтение с правом черновика выбирает draft, публичное — последнюю публикацию
- **THEN** неправильный designSystem MUST NOT приводить к переходу на локальный конфиг или другого субъекта

#### Scenario: Транспортные метаданные

- **WHEN** сервер вернул страницу массива и HTTP-заголовки чтения для списковой операции вне журнала
- **THEN** MCP MUST вернуть структурированные context/items/nextCursor без требования обёртки HTTP-тела
- **THEN** отсутствие обязательных метаданных ограниченной страницы MUST дать BACKEND_UNAVAILABLE, а не ложное успешное завершение списка

#### Scenario: Продолжение по фактической версии
- **WHEN** чтение вернуло опубликованную границу
- **THEN** результат MUST сообщать её номер и `versionId`
- **THEN** связанные чтения одного инструмента MUST использовать эту границу без повторного выбора последней публикации

#### Scenario: Чтение действий журнала

- **WHEN** вызывается `design_system_changes_list` для черновика или опубликованной версии
- **THEN** MCP MUST читать объект страницы `GET /changes/actions` и возвращать компактные действия в `items`, фактический контекст версии и `nextCursor` при наличии продолжения
- **THEN** один пакет MUST давать один элемент результата

#### Scenario: Выпущенный MCP читает прежний список

- **WHEN** MCP версии `cli-v0.1.0` запрашивает первую или следующую страницу `GET /changes` в пределах действующего защитного лимита
- **THEN** сервер MUST вернуть прежний массив предметных записей, `X-DS-Read-Context`, `X-DS-Page-Limit` и совместимый `X-DS-Next-Cursor` при наличии продолжения
- **THEN** прежний декодер MUST успешно прочитать обе страницы с сохранением порядка и состава записей

#### Scenario: Публичная ссылка на журнал
- **WHEN** гость вызывает `design_system_changes_list` по ссылке на публичную дизайн-систему
- **THEN** MCP MUST вернуть штатный отказ доступа к журналу без действий, счётчиков и метаданных снимка

### Requirement: Ссылка на DS без обязательной платформы

Клиент SHALL принимать ссылку `dsbuilder://projects/{projectId}/design-systems/{designSystemId}?version={version}` без platform. Ссылка без version SHALL также приниматься с серверным выбором версии. Явный platform SHALL оставаться поддерживаемым, неизвестное значение SHALL отклоняться. Отсутствующая платформа SHALL NOT подменяться платформой по умолчанию или значением из локального рабочего каталога.

#### Scenario: Чтение модели по ссылке из UI

- **WHEN** пользователь копирует ссылку MCP в тулбаре текущей DS
- **THEN** ссылка MUST содержать projectId, designSystemId и текущую версию (draft или публикацию) без обязательного platform
- **THEN** чтения, не требующие платформы, MUST разрешать контекст с пустым списком платформ
- **THEN** платформенные операции MUST сохранить явное уточнение платформы, если она необходима для операции

### Requirement: API URL задаётся окружением

CLI и MCP launcher SHALL использовать `DSBUILDER_API_URL` для выбора backend и SHALL NOT принимать опцию `--api-url` ни в одной команде. При отсутствии переменной SHALL сохраняться существующий адрес по умолчанию. Успешный login SHALL NOT сохранять активный API URL как отдельную настройку. Локальный `.env` SHALL сохранять существующие правила разрешения контекста; явная ссылка SHALL NOT читать `.env` workspace.

#### Scenario: Общий backend для login и MCP

- **WHEN** CLI auth и MCP запущены с одинаковой переменной окружения DSBUILDER_API_URL
- **THEN** они MUST использовать одинаковый API URL и соответствующую ему сохранённую сессию
- **THEN** переданный `--api-url` MUST отклоняться до сетевых запросов

### Requirement: Четыре завершающих инструмента чтения

MCP SHALL добавить component_properties_get, component_dependencies_get, component_configurations_list, component_tokens_get и documentation_publications_list к реестру первого этапа, используя серверные операции и общий runtime.

#### Scenario: Детали и ссылки компонента

- **WHEN** вызывается properties либо dependencies
- **THEN** MCP MUST явно включить серверные платформенные параметры либо настройки переиспользования без клиентского обхода связей
- **WHEN** component_tokens_get получает appearanceId и полный набор selectedValueIds
- **THEN** результат MUST содержать проверенные tokenId, имена и пути использования без значений темы
- **THEN** неполный набор выбранных осей MUST вернуть INVALID_QUERY

#### Scenario: Список конфигураций

- **WHEN** component_configurations_list получает componentId и необязательную версию
- **THEN** MCP MUST вернуть доступные appearanceId, имена и признак конфигурации по умолчанию с серверной пагинацией
- **THEN** инструмент MUST NOT выдавать стили каталога как конфигурации

#### Scenario: Список публикаций

- **WHEN** вызывается documentation_publications_list с необязательными version/platform и пагинацией
- **THEN** MCP MUST вызвать новый список опубликованных выпусков, включая переиздания, без требования версии модели
- **THEN** контекст MUST содержать фактические данные документации без выдуманного versionId модели

#### Scenario: Один runtime и независимая авторизация

- **WHEN** вызывается составной tool
- **THEN** MCP MUST разрешить runtime один раз и сохранить actor/credential policy
- **THEN** отказ MUST NOT переключать пользователя на ключ или наоборот
- **THEN** доступность tools MUST NOT зависеть от готовности отдельного Change PKCE

### Requirement: Точные схемы и подсказки чтения MCP

Оба средства запуска MCP SHALL объявлять одинаковые обязательные аргументы, выбор версии и назначение каждого инструмента. Описание MUST отличать постраничные списки от чтений одного ресурса и объяснять переход от компонента к конфигурации, осям и итоговым свойствам.

#### Scenario: Обязательные входы
- **WHEN** клиент получает `tools/list`
- **THEN** схема MUST помечать обязательными `componentId`, `appearanceId`, `bindingId`, `kbUrl`, `path` и `query` только для тех инструментов, которые требуют эти поля
- **THEN** отсутствие `selectedValueIds` у `component_config_get` MUST оставаться допустимым для базовых свойств

#### Scenario: Выбор версии модели
- **WHEN** агент читает описание инструмента с выбором модельной версии
- **THEN** описание MUST указывать приоритет явного `version`, версии контекста и серверного выбора: черновик для проектного доступа с правом чтения, последняя публикация для публичного
- **THEN** ответ MUST сохранять фактическую выбранную версию; draftId MUST NOT описываться как versionId публикации

#### Scenario: Поиск конфигурации
- **WHEN** агент читает описания компонентных инструментов
- **THEN** он MUST получить последовательность `components_list`, `component_configurations_list`, `component_variations_get`, `component_config_get` и назначение стабильных ID

### Requirement: Диагностика ошибок чтения MCP

MCP SHALL отличать нарушение формата ответа backend от временной недоступности, сохраняя безопасные сообщения без секретов и тел ответа.

#### Scenario: Некорректный ответ backend
- **WHEN** ответ backend содержит невалидный JSON или несогласованные метаданные чтения
- **THEN** MCP MUST вернуть отдельный код `INVALID_BACKEND_RESPONSE`, который клиент не должен трактовать как временный сбой

#### Scenario: Ошибка авторизации и входа
- **WHEN** чтение модели с OAuth-сессией получает HTTP 401 после предусмотренного единственного обновления сессии
- **THEN** MCP MUST вернуть `AUTH_REQUIRED` с подсказкой `dsbuilder auth login`

#### Scenario: Неизвестный аргумент
- **WHEN** инструмент чтения модели получает неподдерживаемый аргумент
- **THEN** ответ `INVALID_QUERY` MUST назвать этот аргумент

#### Scenario: PAT отклонён сервером
- **WHEN** чтение модели с PAT получает HTTP 401
- **THEN** MCP MUST вернуть `PAT_INVALID` с подсказкой проверить срок, отзыв и значение PAT
- **AND** MUST NOT предлагать auth login как исправление PAT, обновлять OAuth-сессию или повторять запрос с другим типом учётных данных

#### Scenario: Проверка аккаунта недоступна
- **WHEN** запрос с PAT получает HTTP 503 из-за недоступности проверки владельца
- **THEN** MCP MUST вернуть `BACKEND_UNAVAILABLE` без удаления сессии, смены учётных данных или обозначения PAT недействительным

### Requirement: Встроенный MCP-сервер на Windows x64

`dsbuilder.exe mcp serve` SHALL запускать общий MCP-сервер внутри нативного процесса Windows и SHALL предоставлять тот же реестр инструментов и схемы аргументов, что и CLI на macOS.

#### Scenario: Запуск без дополнительных сред выполнения

- **WHEN** MCP-клиент запускает `dsbuilder.exe mcp serve` на Windows x64
- **THEN** сервер MUST ответить на `initialize` и `tools/list` через stdio
- **THEN** сервер MUST NOT запускать Node.js либо JVM-процесс

#### Scenario: Протокольный поток не искажается

- **WHEN** MCP-клиент передаёт несколько сообщений JSON-RPC через stdin
- **THEN** stdout MUST содержать только корректные сообщения протокола без преобразования окончаний строк или повреждения UTF-8
- **THEN** диагностика MUST направляться в stderr без секретов

#### Scenario: Завершение по закрытию входа

- **WHEN** MCP-клиент закрывает stdin после обмена сообщениями
- **THEN** сервер MUST закрыть сессию и HTTP-клиент и завершиться с кодом `0`

### Requirement: Обнаружение проектов и дизайн-систем без workspace

Все средства запуска MCP SHALL предоставлять одинаковые `projects_list` и `design_systems_list(projectId)` без требования локального контекста. Списки SHALL использовать общий выбор PAT/OAuth выбранного backend и SHALL NOT изменять файлы или глобальный выбор процесса.

#### Scenario: Начало диалога без контекста
- **WHEN** агент вызывает `projects_list` вне инициализированного проекта
- **THEN** ответ MUST содержать `items` с ID, именами и описаниями доступных проектов при наличии
- **WHEN** агент вызывает `design_systems_list` с выбранным projectId
- **THEN** ответ MUST содержать projectId и `items` систем этого проекта
- **THEN** отсутствие результатов MUST возвращать пустой список, а не ошибку

#### Scenario: Обязательные параметры и ошибки
- **WHEN** projectId отсутствует у `design_systems_list` или аргумент неизвестен
- **THEN** MCP MUST вернуть `INVALID_QUERY` до backend-запроса
- **WHEN** нет PAT и OAuth-сессии, доступ запрещён, ресурс отсутствует, backend недоступен либо ответ некорректен
- **THEN** MCP MUST вернуть соответственно `AUTH_REQUIRED`, `FORBIDDEN`, `NOT_FOUND`, `BACKEND_UNAVAILABLE` или `INVALID_BACKEND_RESPONSE` без секретов
- **THEN** `AUTH_REQUIRED` MUST содержать подсказку `dsbuilder auth login`

#### Scenario: PAT для обнаружения
- **WHEN** в окружении MCP задан DSBUILDER_API_KEY с PAT
- **THEN** projects_list MUST использовать PAT с projects:read, а design_systems_list — PAT с design-systems:read и проверкой доступа к проекту
- **AND** отказ PAT с 401 MUST вернуть PAT_INVALID без OAuth refresh и перехода на сессию
- **AND** отсутствие scope MUST вернуть FORBIDDEN

### Requirement: Получение версий до создания ссылки

`design_system_versions_list` SHALL дополнительно принимать пару projectId/designSystemId для обнаружения версий без рабочего каталога и готового URI. Прежнее чтение по URI либо локальному контексту SHALL сохраняться.

#### Scenario: Выбор версии агентом
- **WHEN** агент передаёт пару projectId/designSystemId без designSystem URI
- **THEN** сервер MUST проверить доступ через API и вернуть версии с существующей серверной пагинацией limit/cursor
- **THEN** каждый опубликованный вариант MUST содержать канонический `designSystem` URI с его версией без обязательной платформы
- **THEN** описание инструмента MUST объяснять переход авторизованного пользователя от каталогов к версиям, а гостя — от прямой ссылки либо пары ID к версиям и последующим чтениям

#### Scenario: Неоднозначные аргументы
- **WHEN** передан только один ID либо пара ID вместе с designSystem URI
- **THEN** MCP MUST вернуть `INVALID_QUERY` до запроса
- **THEN** сервер MUST NOT заменять ошибочную пару локальным контекстом

#### Scenario: Независимые вызовы
- **WHEN** агент выбрал систему A, затем вызвал чтение со ссылкой на B
- **THEN** чтение MUST использовать B без сохранённого выбора A
- **THEN** выбор MUST NOT создавать `.sdds/config.json`

#### Scenario: Гостевое получение версий
- **WHEN** гость передаёт полную пару ID публичной ДС либо прямую ссылку
- **THEN** инструмент MUST получить только опубликованные версии без входа и запросов каталогов

### Requirement: Контекст мутаций и серверная область дизайн-системы

Мутации MCP SHALL разрешать проект, DS, версию и учётные данные один раз на вызов и выбирать только черновик. REST-запрос SHALL адресовать DS из контекста через `/api/projects/{projectId}/design-systems/{designSystemId}/…`. Сервер MUST запретить изменение ресурса другой DS даже при доступе пользователя к обеим.

#### Scenario: Опубликованная версия
- **WHEN** эффективная версия из аргумента или контекста не draft
- **THEN** MCP MUST вернуть READ_ONLY_VERSION до записи
- **THEN** явный version=draft MUST выбирать черновик той же DS без изменения глобального контекста

#### Scenario: Доступный ресурс другой системы проекта
- **WHEN** контекст выбирает систему A, а передан ID доступного пользователю ресурса системы B того же проекта
- **THEN** сервер MUST отклонить запись, не сохранив изменений ни в A, ни в B
- **THEN** успешный ответ MUST NOT содержать данные B в контексте A

#### Scenario: Создание в явно заданной системе
- **WHEN** MCP создаёт ресурс в разрешённом контексте DS
- **THEN** HTTP-адаптер MUST передать designSystemId в пути согласно scope-design-system-routes
- **THEN** входное тело и query MUST NOT дублировать выбор DS

#### Scenario: Права пользователя и связи ресурсов
- **WHEN** backend отклоняет доступ к ресурсу или несогласованные связанные ID
- **THEN** MCP MUST сохранить соответствующую категорию ошибки и MUST NOT переключать учётные данные или вызывать административный маршрут

### Requirement: Вложенные схемы предметных операций

MCP SHALL объявлять точные закрытые схемы объектов, массивов объектов, перечислений и обязательных полей мутаций. Инструменты MUST NOT принимать произвольные HTTP-маршруты, заголовки авторизации или JSON-строки вместо предметных объектов.

#### Scenario: Некорректный вложенный ввод
- **WHEN** объект значения семейства имеет неизвестное поле или неверный тип platform
- **THEN** вызов MUST завершиться ошибкой аргументов до записи

#### Scenario: Одинаковые схемы
- **WHEN** клиент запрашивает tools/list у любого средства запуска
- **THEN** схемы новых инструментов MUST совпадать, а initialize и tools/list MUST работать без учётных данных

### Requirement: Ревизии и повторяемость мутаций

Каждая мутация SHALL требовать idempotencyKey и передавать его серверу без замены. Переданные базовые предметные редакции MUST сохраняться; семейная запись цвета SHALL требовать редакцию каждой пары. Конфликт MUST NOT запускать автоматический повтор с новой редакцией.

#### Scenario: Повтор команды
- **WHEN** клиент повторяет ту же команду и ключ после полученного ответа либо разрыва соединения
- **THEN** MCP MUST отправить то же тело и ключ существующему API без генерации нового ключа
- **THEN** повтор MUST сохранять серверную идемпотентность и MUST NOT создавать вторую сущность

#### Scenario: Повтор удаления после перезапуска
- **WHEN** удаление выполнено, ответ потерян, а клиент повторяет команду с прежним ключом после перезапуска MCP
- **THEN** MCP MUST отправить исходную команду серверу без обязательного GET удалённого ресурса
- **THEN** сохранённый ответ MUST воспроизводиться существующим серверным механизмом без повторного удаления

#### Scenario: Устаревшая редакция
- **WHEN** сервер отклоняет изменение с переданной базовой редакцией
- **THEN** MCP MUST вернуть конфликт и исходные безопасные серверные детали
- **THEN** клиент MUST NOT заменять базовую редакцию актуальной от своего имени

#### Scenario: Ключ в другой дизайн-системе
- **WHEN** ключ завершённой команды повторён в том же проекте с другой DS
- **THEN** сервер MUST вернуть конфликт повторяемости без воспроизведения ответа другой системы

#### Scenario: Ключ с другим вводом
- **WHEN** повторный вызов использует тот же ключ с другим телом
- **THEN** MCP MUST сохранить серверный отказ повторяемости без записи новой команды

### Requirement: Подтверждённый результат и неопределённый исход

Успех мутации SHALL содержать безопасные context, data и mutation с ключом и доступными серверными метаданными. Возвращённый designSystemId MUST совпадать с подтверждённой сервером DS маршрута. Транспортная неопределённость MUST отличаться от подтверждённого отказа. Неуспех дополнительного чтения MUST NOT отменять факт подтверждённой записи.

#### Scenario: Метаданные усечены
- **WHEN** сервер передал X-DS-Mutation-Metadata-Truncated
- **THEN** MCP MUST сохранить этот факт и перечитать подтверждённые данные для доступных полных редакций
- **THEN** если чтение недоступно, ответ MUST сохранить подтверждённую запись и явно отметить неполноту метаданных

#### Scenario: Область подтверждающего чтения
- **WHEN** после мутации требуются дополнительные чтения из-за усечённых метаданных
- **THEN** MCP MUST ограничиться конкретным ресурсом либо темой операции без перечитывания общих списков всей DS
- **THEN** создание и дублирование конфигурации MUST перечитывать модель новой конфигурации по ID ответа, а не исходную конфигурацию или все оформления
- **THEN** если после удаления адресуемый ресурс отсутствует, MCP MUST явно отметить неполноту подтверждения без обхода всей DS

#### Scenario: Подтверждение превышает лимит
- **WHEN** JSON-тело подтверждающего чтения вместе с путями превышает оставшийся общий бюджет 16 КиБ UTF-8
- **THEN** MCP MUST не включать это тело в ответ и MUST отметить подтверждение неполным
- **THEN** исходные статус, тело, ключ и факт подтверждённой мутации MUST сохраниться
- **THEN** JSON-тела MUST NOT обрезаться до невалидных фрагментов

#### Scenario: Ответ записи потерян
- **WHEN** транспорт не позволяет установить, выполнил ли сервер запись
- **THEN** MCP MUST вернуть OUTCOME_UNKNOWN с исходным ключом и безопасной подсказкой повторить ту же команду
- **THEN** он MUST NOT сообщать, что данные точно не изменены

#### Scenario: Серверные ошибки и секреты
- **WHEN** сервер вернул 400/422, 401, 403, 404 или 409
- **THEN** MCP MUST вернуть соответственно VALIDATION_FAILED, AUTH_REQUIRED, FORBIDDEN, NOT_FOUND или CONFLICT с доступным backendCode и безопасными details
- **THEN** секреты, заголовки авторизации, необработанные тела ответа и трассировки MUST отсутствовать

### Requirement: Гостевой MCP использует явный контекст
Обе точки запуска MCP SHALL поддерживать публичное чтение без входа и обязательного рабочего каталога. Инструмент MUST получить прямую ссылку, допустимую явную пару ID либо локальную конфигурацию; каталоги проектов и ДС MUST оставаться авторизованными.

#### Scenario: Запуск без сессии
- **WHEN** запускается `dsbuilder mcp serve` либо `dsbuilder-mcp serve` без сессии и рабочего каталога
- **THEN** сервер MUST запуститься и предоставить схемы инструментов без скрытого входа

#### Scenario: Прямое чтение без каталогов
- **WHEN** инструмент получает корректный `designSystem` публичной ДС
- **THEN** он MUST выполнить чтение без предварительных `projects_list` и `design_systems_list`

#### Scenario: Нет контекста
- **WHEN** гость вызывает предметное чтение без ссылки и локального конфига
- **THEN** MCP MUST вернуть `CONTEXT_REQUIRED` с указанием прямой ссылки, не предлагая гостевой каталог

#### Scenario: Каталог без входа
- **WHEN** гость вызывает `projects_list` либо `design_systems_list`
- **THEN** MCP MUST вернуть `AUTH_REQUIRED` без списка

#### Scenario: Запись публичной ДС
- **WHEN** гость вызывает инструмент изменения публичной ДС
- **THEN** MCP MUST вернуть `AUTH_REQUIRED` без запроса записи и без смены режима на основании публичности

#### Scenario: Нейтральная подсказка при анонимном 404
- **WHEN** анонимное предметное чтение возвращает 404
- **THEN** MCP MUST сохранить NOT_FOUND и предложить проверить ссылку либо выполнить auth login соответствующего средства запуска
- **THEN** сообщение MUST NOT подтверждать существование приватной ДС и MUST NOT автоматически запускать вход

### Requirement: Поиск в активном каталоге иконок

Обе точки запуска MCP MUST предоставлять инструмент чтения `icons_search`. Он SHALL принимать обязательную непустую строку `query`, необязательные `projectId` или `designSystem`, строковые фильтры `style` и `category`, целые `size` и `limit`. Допустимы размеры 16, 24, 36, начертания `outline`, `outline-bold`, `fill`, `none` и лимит 1–50 с начальным значением 20.

#### Scenario: Совместимость записей каталога
- **WHEN** среди иконок есть повреждённая запись или неизвестный размер
- **THEN** инструмент MUST исключить повреждённые записи и неподдерживаемые размеры до подсчёта совпадений, сохранив иконки с доступными размерами
- **AND** без фильтра `style` новое непустое начертание MUST возвращаться без изменений

#### Scenario: Явный проект и локальное окружение
- **WHEN** передан `projectId` или `designSystem`
- **THEN** инструмент MUST выбирать адрес API без чтения локального `.env` рабочего каталога

#### Scenario: Гостевое чтение
- **WHEN** агент без сессии и локального проекта передаёт ID проекта или ссылку на ДС
- **THEN** инструмент выполняет GET `/api/projects/{projectId}/design-systems/catalog/icons` без входа и предварительного запроса списков проектов и ДС

#### Scenario: Контекст по умолчанию
- **WHEN** оба явных параметра контекста отсутствуют
- **THEN** инструмент использует проект локальной конфигурации или возвращает `CONTEXT_REQUIRED` при её отсутствии

#### Scenario: Ошибка параметров
- **WHEN** переданы оба параметра контекста, пустая строка, неизвестное поле, неверный тип или недопустимое значение фильтра размера, начертания либо лимита
- **THEN** инструмент возвращает `INVALID_ARGUMENT` до чтения каталога

#### Scenario: Поиск по синониму с фильтрами
- **WHEN** запрос « Закрыть » совпадает с синонимом «закрыть», заданы размер 24, категория и начертание
- **THEN** выдача содержит только совпадения со всеми фильтрами и только варианты размера 24

#### Scenario: Порядок и ограничение
- **WHEN** запрос после удаления крайних пробелов совпадает без учёта регистра с подстрокой имени, ключа или синонима нескольких иконок
- **THEN** сначала идут точные совпадения имени или ключа, затем точные синонимы, затем остальные совпадения, внутри групп по имени
- **AND** ответ содержит число всех совпадений `total` и не более `limit` записей в `items`

#### Scenario: Значение для редактора
- **WHEN** найдена иконка с ключом `disclosure.down.fill` и доступным размером 16
- **THEN** запись содержит `name`, `legacyKey`, `category`, `style`, `aliases` и массив `variants` с полями `size`, `value`, `svgUrl`
- **AND** вариант 16 содержит `disclosure.down.fill.16` и ссылку `<assetsBaseUrl>/16/<name>.svg`, без фильтра размера возвращаются все опубликованные размеры по возрастанию

#### Scenario: Нет совпадений
- **WHEN** каталог пуст или совпадений нет
- **THEN** результат успешен и содержит `{"total":0,"items":[]}`

#### Scenario: Ошибка чтения
- **WHEN** сеть недоступна, сервер вернул ошибку, общая структура или метаданные каталога некорректны либо в непустом каталоге нет пригодных записей
- **THEN** инструмент возвращает ошибку чтения MCP без исходного тела HTTP, секретов и трассировки
