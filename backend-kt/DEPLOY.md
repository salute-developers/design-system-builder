# Deploy production stack

Production deployment использует готовые Docker images из GitHub Container Registry (GHCR). GitHub Actions собирает и публикует образы вручную, после чего вызывает deploy webhook нужного Coolify resource. Coolify не собирает исходники на deployment server.

## Состав stack

Корневой [docker-compose.prod.yml](../docker-compose.prod.yml) запускает восемь backend/infra компонентов:

- `gateway`;
- `keycloak` и одноразовый `keycloak-bootstrap`;
- `auth-helper`;
- `projects-service`;
- `documentation-service`;
- `ds-service`.

`client` не входит в production compose. Его статика продолжает собираться отдельным frontend workflow и публиковаться в S3. Экспериментальный `project-publisher` также не входит в этот deployment.

Снаружи через Coolify proxy публикуется только `gateway` на внутреннем порту `8080`. Остальные компоненты доступны по service-name DNS внутри compose network. Keycloak admin console проксируется gateway по `/admin/`.

## Tag policy

Workflow [publish-backend-images.yml](../.github/workflows/publish-backend-images.yml) запускается вручную через GitHub Actions.

Для ветки `dev` поле `release_tag` оставляют пустым. Каждый образ публикуется с mutable-тегом `dev`.

Для ветки `master` обязателен тег формата `release_1.4.0`. Каждый образ получает одновременно versioned-тег и mutable alias:

```text
release_1.4.0
release
```

Одинаковые теги разрешено перезаписывать. PROD Coolify resource всегда использует alias `release`, поэтому workflow не меняет Coolify environment variables между релизами.

## GitHub permissions и Secrets

Workflow публикует в `ghcr.io/<lowercase-repository-owner>/<image>` и вычисляет namespace из `github.repository_owner`. Отдельные registry Variables, username и password для push не нужны. Workflow использует встроенный `GITHUB_TOKEN` с permissions:

```yaml
contents: read
packages: write
```

Repository Secrets:

```text
COOLIFY_TOKEN
COOLIFY_DEV_WEBHOOK
COOLIFY_PROD_WEBHOOK
```

`COOLIFY_TOKEN` должен иметь только deploy permission. Deploy webhook копируется из Configuration → Webhooks соответствующего Coolify resource и должен содержать `force=false`.

## GHCR

1. Доставьте workflow в default branch GitHub и в обе запускаемые ветки `master`/`dev`.
2. Убедитесь, что organization policy разрешает workflow создавать container packages.
3. Первый успешный push создаст восемь packages. Проверьте, что они private, связаны с исходным repository через OCI label и наследуют нужные permissions.
4. Создайте для deployment server PAT classic отдельного технического или выделенного пользователя с минимальным scope `read:packages`. `write:packages`, `delete:packages` и `repo` для pull не нужны. Если organization использует SSO, авторизуйте token для неё.
5. Авторизуйте Docker daemon deployment server тем же системным пользователем, которого Coolify использует для Docker:

```bash
printf '%s' "$GHCR_READ_TOKEN" | \
  docker login ghcr.io \
  --username "$GHCR_USERNAME" \
  --password-stdin
```

6. После первой публикации проверьте pull непосредственно с deployment server:

```bash
docker pull ghcr.io/<organization>/gateway:dev
```

PAT хранится в Docker credential store deployment server, а не в репозитории или GitHub Actions Secrets. Задайте срок действия и процедуру ротации согласно политике организации. Self-hosted Registry для этого deployment не требуется.

## Coolify resources

Создайте два Docker Compose resource из одного репозитория и файла `/docker-compose.prod.yml`.

DEV:

```text
Branch: dev
REGISTRY_HOST=ghcr.io
REGISTRY_NAMESPACE=<lowercase-github-organization>
IMAGE_TAG=dev
DS_COMPOSE_SEED_CORE_CHANNEL=dev
DS_WEB_SEED_CORE_CHANNEL=dev
```

PROD:

```text
Branch: master
REGISTRY_HOST=ghcr.io
REGISTRY_NAMESPACE=<lowercase-github-organization>
IMAGE_TAG=release
DS_COMPOSE_SEED_CORE_CHANNEL=stable
DS_WEB_SEED_CORE_CHANNEL=stable
```

В каждом resource:

1. Заполните остальные variables из корневого `.env.prod.example` отдельными значениями окружения.
2. Назначьте публичный domain только компоненту `gateway`, указав внутренний порт `8080`.
3. Не добавляйте фиксированные host ports.
4. Убедитесь, что deployment server может выполнить `docker pull` приватного образа.
5. Скопируйте authenticated deploy webhook в соответствующий GitHub Secret.

DEV и PROD могут работать на одном server: compose не резервирует фиксированные host ports, а Coolify создаёт отдельную network для каждого resource.

## Ручной запуск workflow

DEV:

1. Откройте GitHub Actions → Publish backend images → Run workflow.
2. Выберите branch `dev`.
3. Оставьте `release_tag` пустым.
4. Запустите workflow.

PROD:

1. Выберите branch `master`.
2. Укажите `release_tag`, например `release_1.4.0`.
3. Запустите workflow.

Workflow собирает matrix из восьми образов для `linux/amd64`. Coolify webhook вызывается только после успешного завершения всей matrix. Успешный webhook response означает, что deployment поставлен в очередь; финальный status и health проверяются в Coolify.

## Локальная проверка compose

Создайте `.env.prod` на основе примера и выполните:

```bash
cp .env.prod.example .env.prod
./deploy.sh --check
```

Если машина авторизована в registry, готовые образы можно подтянуть и запустить:

```bash
./deploy.sh
```

Скрипт валидирует compose, выполняет `docker compose pull`, запускает stack и проверяет `/health` внутри контейнера gateway. Логи:

```bash
./deploy.sh --logs
```

## Ошибки публикации и rollback

Matrix публикует образы напрямую. Если один build/push завершился ошибкой, часть тегов уже может указывать на новый commit, но Coolify webhook не вызывается и работающий stack не меняется. После исправления причины повторно запускайте весь workflow, а не отдельный failed job.

Workflow сериализован по ветке и не допускает одновременную публикацию двух наборов `dev` или двух наборов `release`.

GitHub Actions summary сохраняет commit и digest каждого успешно опубликованного образа. Поскольку `dev`, `release` и даже одинаковый `release_*` являются mutable, для расследования и rollback сверяйте именно digest.

Для rollback переместите alias `dev` или `release` на ранее сохранённые digests и повторно вызовите Coolify deploy webhook. Если старая GHCR package version уже удалена, пересоберите соответствующий Git commit и опубликуйте alias заново.

## Runtime configuration

Минимально проверьте:

- публичные `OIDC_*`, `KEYCLOAK_ISSUER`, `KEYCLOAK_AUDIENCE` и `KC_HOSTNAME`;
- bootstrap admin и PostgreSQL-настройки Keycloak;
- `PROJECTS_DATABASE_URL`, credentials и `PROJECTS_INTERNAL_API_KEY`;
- PostgreSQL URL для `ds-service` и `documentation-service`;
- синхронизация после публикации версии ДС: задайте в ресурсе Coolify базовый HTTPS-адрес `DS_PUBLISH_SYNC_GATEWAY` и секрет `DS_PUBLISH_SYNC_TOKEN`. Compose передаёт их контейнеру `backend`. При пустом значении любой переменной синхронизация отключена. Непустой адрес проверяется при запуске. Некорректный адрес останавливает запуск `backend` с указанием имени переменной.
- S3 credentials для Kotlin `documentation-service`;
- публикация Compose preview plugin: `DS_PLUGIN_S3_*` и `DS_PLUGIN_PUBLIC_BASE_URL` у `ds-service` (пусто: публикация отвечает `503`, адрес плагина `404`), `PREVIEW_PUBLISHER_CLIENT_SECRET` для служебной учётки CI. Адрес плагина строится как `DS_PLUGIN_PUBLIC_BASE_URL/builds/<buildId>/` и префикс `DS_PLUGIN_S3_PREFIX` сам не добавляет: при заданном префиксе `DS_PLUGIN_PUBLIC_BASE_URL` должен указывать на этот префикс (файлы лежат в `<prefix>/builds/<buildId>/`), иначе адрес вернёт `404`.
- каталог иконок: SVG лежат в бакете Compose-плагина под `<iconsPrefix>/<loadId>/<size>/<Name>.svg`. По умолчанию `<iconsPrefix>` — `<DS_PLUGIN_S3_PREFIX>/icons`, публичный адрес — `<DS_PLUGIN_PUBLIC_BASE_URL>/icons`. Чтобы положить иконки рядом с плагинами (например `static/icons` рядом с `static/compose-preview` и `static/web-preview`), задайте вместе `DS_ICON_S3_PREFIX` (например `static/icons`) и `DS_ICON_PUBLIC_BASE_URL` (публичный адрес этого префикса): задан только один из двух — загрузка иконок отвечает `503`. Ключ записи (`DS_PLUGIN_S3_ACCESS_KEY`) должен иметь доступ и к префиксу иконок; публичное чтение и CORS нужны на нём же. Очистка удаляет только каталоги с именем загрузки (12 шестнадцатеричных символов), файлы плагинов не затрагиваются. Загрузка отвечает `503`, пока не заданы `DS_PLUGIN_S3_*` и `DS_PLUGIN_PUBLIC_BASE_URL`. `DS_ICON_KEEP_LOADS` (по умолчанию `3`) задаёт, сколько предыдущих загрузок хранить кроме активной, `DS_ICON_ORPHAN_GRACE_HOURS` (по умолчанию `24`) — через сколько часов файлы без строки в БД удаляются. На префиксе `icons/` нужны публичное чтение и CORS для origin клиента, как для плагина.
- публикация web preview plugin: `DS_WEB_PLUGIN_S3_BUCKET`, `DS_WEB_PLUGIN_S3_PREFIX` и `DS_WEB_PLUGIN_PUBLIC_BASE_URL` у `ds-service`; адрес S3, регион, ключи, path-style, лимиты и очистка общие с Compose (`DS_PLUGIN_*`). На стендах — тот же бакет, что у Compose, с префиксом `design-system-builder/web-preview` (не вложенным ни в префикс Compose, ни в префикс клиента) и `DS_WEB_PLUGIN_PUBLIC_BASE_URL`, указывающим на этот префикс. Без бакета, ключей или публичного адреса web, а также при префиксе, пересекающемся с ключами Compose, хранилище web считается ненастроенным: публикация web отвечает `503`, адрес web-плагина `404`, Compose работает как раньше. Значения заводятся в Coolify, файлы `.env.*` не меняются.

`KEYCLOAK_ISSUER` должен совпадать с публичным issuer URL. Внутренние адреса сервисов уже заданы через compose service-name DNS. Не включайте для stack опцию Coolify `Connect to Predefined Network`, иначе одинаковые service names разных environments окажутся в общей сети и начнут конфликтовать. Реальные `.env`, GHCR PAT, Coolify tokens и webhook URLs не должны попадать в git или логи.

## Служебная учётка публикации Compose preview plugin

Для регистрации нового Compose Core из CI задайте `DS_COMPOSE_PREVIEW_CI_ENVIRONMENT=dev` на dev или `prod` на prod и `DS_COMPOSE_PREVIEW_CI_SUBJECT` со значением `sub` токена служебной учётки этого стенда. Это ID служебного пользователя Keycloak. Роль `compose_preview_publisher` по-прежнему обязательна. Без настроек публикация CI с явным источником отклоняется. Для увеличения лимита чтения статусов PR можно задать `DS_PREVIEW_GITHUB_TOKEN` с правом чтения репозитория `plasma-android`.

CI репозитория `plasma-android` публикует плагин служебной учёткой Keycloak `dsbuilder-preview-publisher` (`client_credentials`) с единственной ролью `compose_preview_publisher`. Учётка принимается только маршрутами публикации `POST /api/admin/compose-preview/plugin-builds` и `POST /api/admin/web-preview/plugin-builds` (роль и заголовок `X-Compose-Preview-Publisher` общие для обеих платформ): импорт API-меты остаётся за системным администратором, а проектные маршруты требуют членства в проекте.

- **Выдача.** Задайте `PREVIEW_PUBLISHER_CLIENT_SECRET` (по умолчанию имя клиента `dsbuilder-preview-publisher`, `PREVIEW_PUBLISHER_CLIENT_ID`) и перезапустите bootstrap Keycloak: он создаёт роль, клиент, audience mapper и назначает роль service account. Без секрета клиент не создаётся.
- **Передача.** Секрет и адрес API окружения передаются команде `plasma-android` как секреты репозитория `DSB_CLIENT_ID_<ENV>`, `DSB_CLIENT_SECRET_<ENV>`, `DSB_API_URL_<ENV>`. Не отправляйте секрет в чатах и не коммитьте.
- **Ротация и отзыв.** Смените `PREVIEW_PUBLISHER_CLIENT_SECRET` и перезапустите bootstrap (секрет клиента обновляется); для немедленного отзыва отключите клиент в Keycloak. Токены короткоживущие и не сохраняются на диск.
- **Хранилище плагина.** Ключ записи `DS_PLUGIN_S3_ACCESS_KEY` должен быть ограничен префиксом `DS_PLUGIN_S3_PREFIX`; префикс не должен быть вложен в префикс клиента, иначе выкладка клиента с `--delete-removed` удалит файлы плагина. На префиксе нужны публичное чтение и CORS для origin клиента. То же относится к префиксу web `DS_WEB_PLUGIN_S3_PREFIX` (`design-system-builder/web-preview`): ключ записи общий, поэтому его право должно покрывать оба префикса.
