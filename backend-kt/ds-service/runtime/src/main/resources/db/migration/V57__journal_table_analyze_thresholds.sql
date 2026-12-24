-- Пороги автоанализа таблиц дизайн-системы (change keep-journal-reads-bounded). По умолчанию PostgreSQL
-- пересобирает статистику после 50 + 10 % изменённых строк. На таблицах в сотни тысяч и миллионы строк
-- строки новой дизайн-системы (8–15 тыс. на таблицу) до этого порога не дотягивают: планировщик оценивает
-- её выборку в одну строку, и запросы журнала уходят во вложенные циклы на минуты. При 0.002 + 2000 пересбор
-- запускает уже одна новая дизайн-система даже на таблице в 2 млн строк. Новая таблица со столбцом
-- design_system_id задаёт те же параметры в своей миграции; это проверяет
-- JournalTableAnalyzeThresholdsPostgresIntegrationTest.
-- journal_actions связана с ДС через design_system_version_id и в набор не входит: SQL журнала её не читает,
-- обращения идут по первичному ключу. Новый запрос журнала по ней должен задать пороги отдельно.
-- ANALYZE сразу исправляет статистику таблиц от 64 страниц, собранную до выкатки. Данные не меняются.
--
-- Выкат: ALTER TABLE ... SET и ANALYZE берут SHARE UPDATE EXCLUSIVE; чтение и запись строк не ждут, но идущая
-- автоочистка таблицы конфликтует. Миграция ждёт блокировку не дольше lock_timeout и после 55P03 откатывается
-- целиком; перезапуск сервиса применяет V56 заново.
--
-- Откат: прежний код с этими параметрами работает. Вернуть значения по умолчанию можно новой миграцией
-- с ALTER TABLE ... RESET (autovacuum_analyze_scale_factor, autovacuum_analyze_threshold).
SET LOCAL lock_timeout = '5s';

DO $$
DECLARE
    target regclass;
BEGIN
    FOR target IN
        SELECT c.oid::regclass
        FROM pg_class c
        JOIN pg_attribute a ON a.attrelid = c.oid
        WHERE c.relkind = 'r'
          AND c.relnamespace = 'public'::regnamespace
          AND a.attname = 'design_system_id'
          AND NOT a.attisdropped
        ORDER BY c.relname
    LOOP
        EXECUTE format(
            'ALTER TABLE %s SET (autovacuum_analyze_scale_factor = 0.002, autovacuum_analyze_threshold = 2000)',
            target
        );
        -- Таблицу меньше 64 страниц не анализировать, как и фоновый пересбор ds-service: статистика крошечной
        -- таблицы закрепляет полные просмотры в планах соединения (в том числе проверок внешних ключей и
        -- предикатных блокировок SERIALIZABLE), пока таблица растёт.
        IF pg_relation_size(target) >= 64 * current_setting('block_size')::bigint THEN
            EXECUTE format('ANALYZE %s', target);
        END IF;
    END LOOP;
END
$$;
