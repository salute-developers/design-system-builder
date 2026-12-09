# Identity Gateway

## Production bootstrap

`keycloak-bootstrap` использует отдельный образ Python стандартной библиотеки и Admin REST API.
Shell entrypoint и переменные `docker-compose.prod.yml` сохранены. JVM и `kcadm.sh` не запускаются.
Первый и повторный запуск сохраняют конфигурацию realm, профиля, клиентов, PKCE, audience и ролей.
Preview publisher создаётся только при заданном `PREVIEW_PUBLISHER_CLIENT_SECRET`.

Bootstrap обеспечивает `user → offline_access` и обеспечивает `offline_access` в роли realm по умолчанию.
Существующим пользовательским аккаунтам без эффективной `offline_access` добавляется эта роль;
служебные аккаунты исключаются из прямой выдачи роли. Уже назначенные роли сохраняются.
Для `dsbuilder-figma-plugin` область `roles` подключается как Default, `offline_access` — как Optional,
а mapper передаёт `realm_access.roles` в access token. Bootstrap использует подходящий mapper
общей области или настраивает его непосредственно у Figma-клиента. При `fullScopeAllowed=false`
клиенту разрешены `user`, `offline_access`, `system_admin`; сторонние разрешения сохраняются.
`system_admin` создаётся при отсутствии, но пользователям и роли по умолчанию не назначается.
После развёртывания обновлённого образа нужно повторно выполнить `keycloak-bootstrap` и заново войти
в плагине, чтобы получить токены с актуальными правами.
Ошибка обязательной настройки завершает bootstrap ненулевым кодом, без вывода секретов и ответов API.

Узкая проверка из корня репозитория:

```bash
python3 -m unittest discover -s backend-kt/identity-gateway/keycloak -p 'test_bootstrap.py' -v
```

Проверка на настоящем Keycloak требует работающего Docker и локального образа
`quay.io/keycloak/keycloak:26.6.1`. Она создаёт отдельный контейнер со случайным портом на loopback
и удаляет его после проверки; рабочие контейнеры не используются. Проверяются повторный bootstrap,
права существующего и нового пользователя, сохранность прав служебного аккаунта, реальный access token с `system_admin` и refresh token
типа `Offline`. Для проверки выдачи токенов парольный вход включается только в одноразовом контейнере;
полный Device Authorization flow этот тест не проверяет. Отсутствие Docker/образа завершает тест ошибкой.

```bash
python3 -m unittest discover -s backend-kt/identity-gateway/keycloak -p 'test_bootstrap_integration.py' -v
```

Identity Gateway - локальная и production-ready основа аутентификации DS Builder:

- Keycloak отвечает за identity пользователей, login, self-registration, refresh tokens и global roles.
- nginx Gateway является edge-точкой входа для browser/API traffic.
- Auth Helper проверяет Keycloak JWT для user-scoped и project-scoped запросов Gateway и возвращает trusted request-context headers.
- Auth Helper также проверяет project-bound access keys для machine-to-machine project-scoped запросов.
- `projects-service` является source of truth для project membership и effective project role checks.

## Project Access Keys

Gateway поддерживает два типа project-scoped авторизации:

- `Authorization: Bearer <jwt>` для user actor.
- `Authorization: ProjectKey <access-key>` или `Authorization: <access-key>` для `project_key` actor.

Project access key используется только для project-scoped routes, например:

```text
/projects/{projectId}
/projects/{projectId}/members
/projects/{projectId}/...
```

Для project key flow Gateway:

1. читает `Authorization`;
2. отличает JWT от project access key;
3. вызывает `projects-service` internal endpoint `POST /internal/access-keys/verify`;
4. при успехе прокидывает downstream trusted headers:
   `X-Actor-Type: project_key`, `X-Project-Id`, `X-Project-Key-Id`, `X-Project-Scopes`.

Scope для `project_key` вычисляются в `projects-service`. Gateway сам scope не вычисляет и не расширяет.

## Локальный запуск

При необходимости можно создать [`.env.local.example`](./.env.local.example) -> `identity-gateway/.env.local`. Скрипт [start-local.sh](../start-local.sh) автоматически подхватит этот файл перед запуском compose и bootstrap Keycloak.

```bash
cp identity-gateway/.env.local.example identity-gateway/.env.local
./start-local.sh --detach
```

Основные URL:

| URL | Назначение |
| --- | --- |
| `http://localhost:8080/auth/login` | Страница входа пользователя |
| `http://localhost:8080/auth/register` | Страница self-registration |
| `http://localhost:8080/auth/account` | Keycloak account console |
| `http://localhost:8080/auth/logout` | Browser logout через Keycloak |
| `http://localhost:8080/api/projects` | Gateway entrypoint для Projects API |
| `http://localhost:8090/admin` | Keycloak admin console |
| `http://localhost:8091/health` | Healthcheck Auth Helper |

Локальный compose stack также поднимает внутренние `projects-db` и `projects-service`. Они используются самим Gateway и не требуют отдельного standalone запуска `projects-service` для обычной e2e разработки.

Admin credentials для локальной разработки:

```text
admin / admin
```

Seed users:

```text
user@example.com / password
user2@example.com / password
admin@example.com / password
```

При старте локального stack корневой `start-local.sh` также bootstrap-ит confidential client `projects-service` в Keycloak и назначает service account read-only роли для user lookup (`query-users`, `view-users`, `view-clients`). Первые две роли используются для поиска участника по email. Роль `view-clients` нужна для поиска внутреннего ID клиента при повторной проверке клиентской роли администратора. Перед обновлением существующего контура повторите bootstrap Keycloak.

Если меняется код `projects-service`, который используется через Gateway, достаточно пересобрать именно этот stack:

```bash
./start-local.sh --down
./start-local.sh --detach
```

Остановить stack:

```bash
./start-local.sh --down
```

Быстрая smoke-проверка token/API flow:

```bash
./smoke/check-api-flow.sh
```

Быстрая smoke-проверка browser login flow:

```bash
./smoke/check-browser-flow.sh
```

## Short URL

Gateway предоставляет короткие user-facing URL:

```text
/auth/login
/auth/register
/auth/account
/auth/logout
```

Они полезны не только локально. В production их тоже имеет смысл оставить как стабильный фасад Gateway:

- frontend и пользователи не зависят от внутренних Keycloak paths;
- можно менять realm/client/Keycloak deployment без переписывания ссылок в UI;
- Gateway остается единой публичной точкой входа;
- проще добавлять rate limit, access logs, security headers и audit.

При этом стандартные OIDC endpoints лучше тоже оставлять доступными через Gateway, потому что OIDC libraries и discovery metadata ожидают canonical paths:

```text
/realms/dsbuilder/.well-known/openid-configuration
/realms/dsbuilder/protocol/openid-connect/auth
/realms/dsbuilder/protocol/openid-connect/token
/realms/dsbuilder/protocol/openid-connect/certs
```

То есть красивые URL - это удобный фасад для human-facing действий, а canonical OIDC endpoints - стабильный контракт для SDK и discovery.

## Login flow для frontend

Frontend приложения должны использовать Authorization Code Flow with PKCE. Ниже тот же flow, но уже в практическом виде: что именно делает браузер, что делает frontend-код, и в какой момент появляется JWT.

### Что происходит по шагам

1. Пользователь нажимает кнопку "Войти" в UI.
2. Frontend генерирует случайный `code_verifier`.
3. Frontend вычисляет `code_challenge = BASE64URL(SHA256(code_verifier))`.
4. Frontend сохраняет `code_verifier` во временном client state до завершения login flow.
5. Browser уходит на authorization endpoint Keycloak через Gateway.
6. Пользователь вводит login/password на странице Keycloak.
7. Keycloak редиректит browser на `redirect_uri` frontend-приложения с query-параметром `code`.
8. Frontend callback handler читает `code`, берет сохраненный `code_verifier` и вызывает token endpoint.
9. Keycloak возвращает `access_token`, `refresh_token`, `id_token`.
10. Frontend сохраняет session state по выбранной архитектуре и начинает вызывать protected API с `Authorization: Bearer <access_token>`.

Важно: `code` из callback URL - это не JWT. Это короткоживущий одноразовый authorization code, который сам по себе не дает доступа к API.

### Кто за что отвечает

| Компонент | Ответственность |
| --- | --- |
| Keycloak | Login UI, учетные данные, выдача authorization code и tokens |
| Gateway | Публичная точка входа, proxy до Keycloak, защита project-scoped API через Auth Helper |
| Frontend | Запуск login flow, хранение PKCE state, callback handler, token exchange, вызовы API |
| Auth Helper | Проверка Bearer JWT и project access key для project-scoped API, формирование trusted headers |

### Схема login flow

```mermaid
sequenceDiagram
    participant U as Пользователь
    participant FE as Frontend
    participant GW as Gateway
    participant KC as Keycloak
    participant AH as Auth Helper
    participant API as Downstream API

    U->>FE: Нажимает "Войти"
    FE->>FE: Генерирует code_verifier и code_challenge
    FE->>GW: Redirect на /realms/.../auth
    GW->>KC: Proxy authorization request
    KC-->>U: Страница логина
    U->>KC: Вводит login/password
    KC-->>FE: Redirect на /auth/callback?code=...
    FE->>KC: POST /realms/.../token с code и code_verifier
    KC-->>FE: access_token, refresh_token, id_token
    FE->>GW: Запрос к /projects/{projectId}/... с Bearer token
    GW->>AH: Проверка JWT и project context
    AH-->>GW: Allow + trusted headers
    GW->>API: Proxy запроса с trusted headers
```

### Login redirect

Для ручной проверки можно открыть короткий URL:

```text
http://localhost:8080/auth/login
```

Он редиректит на realm authorization endpoint:

```text
http://localhost:8080/realms/dsbuilder/protocol/openid-connect/auth
```

Но для реальной frontend-интеграции обычно используется не просто переход на `/auth/login`, а полноценная сборка authorization URL с PKCE-параметрами. Пример:

```text
GET http://localhost:8080/realms/dsbuilder/protocol/openid-connect/auth
  ?client_id=dsbuilder-api
  &response_type=code
  &scope=openid
  &redirect_uri=http://localhost:3000/auth/callback
  &code_challenge=<base64url-sha256-code-verifier>
  &code_challenge_method=S256
```

Параметры:

| Параметр | Значение |
| --- | --- |
| `client_id` | OIDC client в realm, сейчас `dsbuilder-api` |
| `response_type=code` | Просим authorization code flow |
| `scope=openid` | Базовый OIDC scope |
| `redirect_uri` | URL frontend callback handler |
| `code_challenge` | SHA-256 от `code_verifier` в Base64URL |
| `code_challenge_method=S256` | Говорим Keycloak, что используем PKCE через SHA-256 |

В `redirect_uri` нужно передавать реальный callback URL frontend-приложения. Сейчас local realm рассчитан на локальный запуск; когда появится UI, добавь его callback URL и web origins в `keycloak/dsbuilder-realm.json`.

### Обработчик callback

Обработчик callback должен жить во frontend-приложении или в будущем BFF/session service, а не в Auth Helper.

## Production docker-compose

Для production используется общий корневой [docker-compose.prod.yml](../../docker-compose.prod.yml), env-шаблон [`.env.prod.example`](../../.env.prod.example), отдельный nginx-шаблон [nginx.prod.conf.template](./gateway/nginx.prod.conf.template) и встроенный `keycloak` stack.

Для локальной разработки используется отдельный конфиг [nginx.local.conf](./gateway/nginx.local.conf), чтобы не смешивать dev и production routing.

Что входит в stack:

- `gateway` как единственная публичная точка входа;
- `keycloak` во внутренней сети compose;
- `auth-helper` и `projects-service` только во внутренней сети compose;
- все runtime-переменные контейнеров объявлены прямо в корневом `docker-compose.prod.yml` через `${VAR}`, поэтому одинаково работают и с локальным `--env-file .env.prod`, и с переменными окружения, заданными платформой деплоя;
- `auth-helper` и встроенный `projects-service` собираются с `build.context: ./backend-kt`: их Dockerfile нужны общие Gradle wrapper и convention plugins;
- внешние PostgreSQL для `keycloak` и `projects-service` задаются через env.

Что нужно заполнить перед запуском:

- admin credentials и DB credentials для `keycloak`;
- общий `PROJECTS_INTERNAL_API_KEY` для связки `auth-helper -> projects-service`;
- публичные адреса Keycloak (`KEYCLOAK_ISSUER` и `KC_HOSTNAME`); внутренние адреса уже используют compose DNS `keycloak`;
- `OIDC_REDIRECT_URI` и `OIDC_WEB_ORIGIN` без `localhost`, например `https://app.example.com/auth/callback` и `https://app.example.com`.

Запускать production compose нужно из корня checkout репозитория.

Пример запуска на сервере:

```bash
cp .env.prod.example .env.prod
docker compose --env-file .env.prod -f docker-compose.prod.yml up --build -d
```

Важно:

- `KEYCLOAK_ISSUER` должен совпадать с публичным URL, который попадет в claim `iss`;
- JWKS и Keycloak Admin API внутри stack используют `http://keycloak:8080`;
- `KC_DB_URL_DATABASE`, `KC_DB_USERNAME` и `KC_DB_PASSWORD` выводятся автоматически из `KEYCLOAK_POSTGRES_*`;
- все downstream-сервисы доступны gateway по compose service names, публичные домены для них не нужны.

Production nginx дополнительно публикует:

- `/admin/` - Keycloak admin console через gateway;
- `POST /auth/token` - alias для Keycloak token endpoint;
- `POST /auth/logout` - alias для Keycloak OIDC logout endpoint.

Прямой `KEYCLOAK_ADMIN_PORT` в production compose по умолчанию привязан к `127.0.0.1`; для внешнего доступа используйте gateway `/admin/`.

Production Keycloak bootstrap отключает self-registration, email verification и password reset через email. Realm user profile не требует `email`, `firstName` и `lastName`, поэтому ручной пользователь в admin console может состоять только из `username` и `password`. `/auth/login`, `/auth/register`, canonical registration endpoint и browser registration action в production закрыты и возвращают `404`; авторизация идет через `POST /auth/token`.

Пример callback URL:

```text
http://localhost:3000/auth/callback?code=<authorization-code>&session_state=<session-state>
```

Минимальный алгоритм обработчика callback:

1. Прочитать `code` из query-параметров.
2. Проверить, что в локальном client state есть сохраненный `code_verifier`.
3. Отправить `POST` на token endpoint.
4. Получить `access_token`, `refresh_token`, `id_token`.
5. Сохранить session state согласно frontend-архитектуре.
6. Очистить временный login state, связанный с PKCE.
7. Перевести пользователя на защищенный экран приложения.

Если пользователь вернулся на callback без `code`, это неуспешный login flow или отмена авторизации. Такой сценарий frontend тоже должен обрабатывать явно.

### Token exchange

Canonical token endpoint:

```text
POST http://localhost:8080/realms/dsbuilder/protocol/openid-connect/token
```

Для token exchange лучше использовать canonical endpoint или discovery metadata. OIDC libraries лучше настраивать через discovery:

```text
GET http://localhost:8080/realms/dsbuilder/.well-known/openid-configuration
```

Тело запроса:

```text
grant_type=authorization_code
client_id=dsbuilder-api
code=<authorization-code>
redirect_uri=<same-redirect-uri-used-for-login>
code_verifier=<original-code-verifier>
```

Content type:

```text
application/x-www-form-urlencoded
```

Пример запроса:

```bash
curl -X POST http://localhost:8080/realms/dsbuilder/protocol/openid-connect/token \
  -H 'Content-Type: application/x-www-form-urlencoded' \
  -d 'grant_type=authorization_code' \
  -d 'client_id=dsbuilder-api' \
  -d 'code=<authorization-code>' \
  -d 'redirect_uri=http://localhost:3000/auth/callback' \
  -d 'code_verifier=<original-code-verifier>'
```

Успешный ответ содержит:

- `access_token` - Bearer JWT для вызова API;
- `refresh_token` - token для продления session;
- `id_token` - OIDC identity token для UI/identity use cases;
- `expires_in`, `refresh_expires_in`, `token_type`, `scope`.

### Что frontend делает с токенами

В рамках этой foundation frontend должен считать `access_token` единственным входом в protected API:

```text
Authorization: Bearer <access_token>
```

`id_token` не используется для авторизации project-scoped API. `refresh_token` нужен только для продления пользовательской session.

Точная стратегия хранения токенов зависит от архитектуры UI:

- SPA без BFF обычно хранит session state на клиенте и сама делает refresh flow;
- BFF/service-session вариант хранит токены на серверной стороне и отдает браузеру cookie-сессию.

В этой change реализована только foundation для JWT validation на gateway side. Browser session management сюда не входит.

### Что именно проверять при интеграции frontend

Если frontend login flow реализован правильно, то должны выполняться все пункты:

1. Browser открывает login page через Gateway.
2. После успешного логина frontend получает callback с `code`.
3. Callback handler успешно меняет `code` на `access_token`.
4. Вызов protected API с `Authorization: Bearer <access_token>` больше не получает `401`.
5. Project-scoped API проходит через Gateway и доходит до downstream.

Для локальной проверки уже есть smoke-скрипты:

```bash
./smoke/check-browser-flow.sh
./smoke/check-api-flow.sh
```

Первый проверяет browser-facing login chain через Gateway. Второй проверяет получение токена и проход через protected API.

## Protected API requests

После login protected project routes вызываются через Gateway:

```text
GET http://localhost:8080/api/projects/{projectId}/...
Authorization: Bearer <access_token>
```

Gateway вызывает Auth Helper перед проксированием project-scoped routes. Downstream-сервисы получают trusted headers только от Gateway:

```text
X-Actor-Type
X-User-Id
X-Project-Id
X-Project-Role
X-System-Admin
```

Внешние клиенты не должны рассчитывать на самостоятельную передачу этих headers. Gateway удаляет incoming trusted headers и устанавливает новые только после allow-ответа Auth Helper.

## Текущий scope foundation

Эта foundation не реализует frontend session и callback UI.

При этом локальный stack уже интегрирован с `projects-service` как source of truth для project membership и project-scoped RBAC:

- `auth-helper` использует HTTP access-check до `projects-service`;
- `projects-service` поддерживает add-member по email зарегистрированного Keycloak user;
- local bootstrap создает Keycloak client `projects-service` для read-only lookup через Admin API.

## Тема браузерного входа CLI/MCP и IDE

Тема `keycloak/themes/dsbuilder/login` наследует штатную тему `keycloak` версии
из Dockerfile. Оболочка `template.ftl` адаптирована из штатного шаблона Keycloak 26.6.1;
`login.ftl` повторяет геометрию формы web-клиента и отправляет данные штатному
обработчику Keycloak. Дополнительные шаги наследуют штатные шаблоны.
Весь интерфейс темы и серверные ошибки русские, в том числе при английском
языке realm. Регистрация и блок «Запросить доступ» в форме не отображаются.
Inter Regular/SemiBold поставляются локально вместе с OFL в `resources/fonts`.
При обновлении Keycloak сверяйте изменения `theme/base/login/template.ftl`,
`login.ftl` и `messages_ru.properties` с адаптированными файлами темы. Оформление и
локальные изображения повторяют страницу входа `js/apps/client`; при изменении
этих изображений их копии в теме нужно обновлять вместе.

Только клиент `dsbuilder-studio-plugin` получает `attributes.login_theme=dsbuilder`.
Тема realm и React-страница входа web-клиента сохраняются. PKCE S256, audience и
loopback redirect не зависят от оформления.

В локальном контуре каталог темы монтируется через `docker-compose.local.yml`.
После изменения compose нужно пересоздать контейнер Keycloak. Импорт realm
настраивает тему при первом запуске; для существующего realm нужно через
административную консоль Keycloak у клиента `dsbuilder-studio-plugin` выбрать
Login theme `dsbuilder`. Сброс данных для смены темы не нужен.

В производственном контуре тема включена в образ Keycloak; после его пересборки
нужно выполнить существующую процедуру `bootstrap-production-keycloak.sh`, которая
назначает тему как новому, так и существующему клиенту. При обновлении Keycloak
проверяются основная форма, ошибки, дополнительные шаги и успешный PKCE-вход без
активной SSO-сессии. Для отката оформления удалите атрибут `login_theme` клиента
(и его назначение из конфигурации при следующем развёртывании); PKCE и сохранённые
сессии менять не требуется.
