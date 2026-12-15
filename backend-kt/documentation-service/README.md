# Documentation Service

## Private lexical search

`GET /documentation/search` ищет только внутри active publication trusted project. Обязательные параметры:
`designSystemId`, `version`, `platform`, `query`; `subject` можно повторять, значения объединяются как OR. `cursor`
является offset в bounded candidate window, `limit` по умолчанию равен 20 и ограничен runtime configuration.

`query` трактуется как literal text. Сервис не интерпретирует кавычки, `-` или `OR` как advanced operators. Canonical
normalization сохраняет `.`, `-`, `_`, `:`, `@`, `?` в exact representation и дополнительно разбивает CamelCase,
qualified, kebab-case и snake_case identifiers. Пустой после normalization запрос возвращает `400`.

Structured results содержат прежние поля и optional `matchType`/`termType`; markdown results — прежние поля и optional
`matchType`/`matchedFields`. `rank` сохранён для совместимости markdown DTO, но не является стабильной или сопоставимой
между каналами оценкой. Snippet — bounded plain text вокруг lexical match, не доверенный HTML.

Search является lexical-only: exact/prefix/bounded trigram structured lookup плюс technical, Russian и English PostgreSQL
FTS. Semantic и cross-language equivalence, автоматический перевод, embeddings и LLM reranking не гарантируются.
Profile `lexical-v2` индексирует raw и CamelCase-tokenized technical representations. Exact page title и terminal title
token (например, `Button` в `BasicButton`) ранжируются выше generic title/body frequency и отражаются в `matchType` как
`title-exact` или `title-token-suffix`.

## Ranking profile and operations

Default profile `lexical-v2` задаётся `DOCUMENTATION_SEARCH_*`: per-channel/total candidate limits, fuzzy minimum length
and threshold, RRF constant/weights и snippet bounds. Значения не содержат secrets. Standard telemetry включает только
latency, candidate/result counts, zero-result и низкокардинальные match channels; raw query, project и publication labels
не записываются.

До первого production deployment схема поставляется одной Flyway baseline migration `V1__documentation_schema.sql`.
Она сразу создаёт финальные generated technical/Russian/English projections, composite B-tree `text_pattern_ops` indexes
для anchored literal prefix и GIN/trigram indexes для fuzzy lookup без legacy search columns. После первого production
deployment baseline не переписывается: все последующие изменения добавляются новыми versioned migrations. Для больших
production tables будущие GIN indexes следует создавать `CONCURRENTLY` отдельной
операционной процедурой, если обычная transactional migration создаёт неприемлемую блокировку.

Representative plan verification выполняется на production-like PostgreSQL через `EXPLAIN (ANALYZE, BUFFERS)` для
exact, prefix, trigram и каждого FTS channel. Проверяются publication/subject filters до `LIMIT`, использование B-tree
prefix и GIN/trigram indexes и отсутствие snippet/ranking work вне hard candidate window.

## Повторная загрузка документации

После проверки доступа и принадлежности дизайн-системы сервис сравнивает SHA-256 исходных байтов `tar.gz` в
пределах проекта. Для активного или обрабатываемого архива повторный POST возвращает прежние `bundleId` и `jobId`.
Статус обработки доступен по `jobId`. Изменённый архив той же версии проходит обычную публикацию.

Миграция V3 добавляет `documentation_upload_reservations`. Новый ключ резервируется до первой записи в S3;
после commit bundle/job резерв снимается. Незавершённый запрос оставляет резерв для повтора, включая случай,
когда S3 успел сохранить объект. Существующие публикации сервис находит по сохранённому SHA-256.

Для ещё сохранённого заменённого архива повтор использует прежние ключи и возвращает снимок через обычный
процесс публикации. Если очистка уже затронула снимок, запрос вернёт 503 до завершения очистки. После полного
удаления доступна новая загрузка. Повтор завершившегося ошибкой задания использует сохранённый исходный архив.

## Publication cleanup rollout

Миграция `V2__publication_cleanup_lifecycle.sql` создаёт очередь для новых и уже существующих `superseded` публикаций.
Фоновая очистка по умолчанию выключена (`DOCUMENTATION_CLEANUP_ENABLED=false`), а замена активной публикации создаёт
задание с задержкой `DOCUMENTATION_CLEANUP_GRACE_SECONDS` (по умолчанию 24 часа). Первый запуск можно ограничить одной публикацией.

1. Выполните `./tools/e2e documentation-publication-lifecycle` на локальном Docker или CI. Сценарий использует
   одноразовый проект Compose с PostgreSQL и MinIO.
2. При выключенной фоновой очистке выберите одну заменённую публикацию. В БД документации выполните:

   ```sql
   SELECT j.publication_id, p.project_id, p.design_system_id, p.design_system_version, p.platform, j.eligible_at
   FROM publication_cleanup_jobs j
   JOIN documentation_publications p ON p.id = j.publication_id
   WHERE j.state = 'pending' AND j.eligible_at <= now() AND p.status = 'superseded'
     AND NOT EXISTS (SELECT 1 FROM active_documentation_publications a WHERE a.publication_id = p.id)
   ORDER BY j.eligible_at LIMIT 1;
   ```

3. Укажите выбранный UUID в `publication_id`. Команда запускается отдельным процессом из образа установленной версии.
   `preview` открывает транзакцию PostgreSQL только для чтения и выводит JSON Lines с полями `bucket`, `key`, `size`.
   Проверьте перечень объектов, текущую страницу и её изображения. Сохраните исходный архив и проверьте восстановление
   копии БД в отдельной базе, если требуется сохранить историю заменённой публикации.

   ```bash
   docker compose -f docker-compose.prod.yml run --rm --no-deps -T --entrypoint java backend \
     -cp /app/backend.jar com.dsbuilder.documentation.app.PublicationCleanupCommand preview "$publication_id"
   ```

4. Для удаления **только этого снимка** выполните ту же команду с `apply` вместо `preview`.
   Адресная команда проверяет совпадения пар bucket/key с активными публикациями. При конфликте обработка
   блокируется до удаления. Захват учитывает срок ожидания, состояние задания и аренду. Ненулевой код завершения
   означает, что очистка не подтверждена. При временной ошибке S3 часть объектов могла уже удалиться:
   дождитесь `next_attempt_at` и повторите `apply` с тем же UUID. Проверьте доступность активной страницы и ресурсов.
5. Если нужно обработать всю очередь, включите `DOCUMENTATION_CLEANUP_ENABLED=true` и примените конфигурацию
   backend. Воркер обрабатывает готовые задания подряд. Наблюдайте за `publication_cleanup_queue`,
   `publication_cleanup_transition`, задержкой ответов API и ошибками S3. Для остановки очереди верните
   `false` и примените конфигурацию. Восстановление уже удалённых объектов требует резервной копии.
