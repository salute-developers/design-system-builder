-- Техническая смена формы JSON во всех границах и основе сравнения новых тем.
-- Приложение на время миграции не должно писать данные. Блокировки исключают
-- конкурентную запись; Flyway выполняет весь файл в одной транзакции.
SET LOCAL lock_timeout = '10s';
LOCK TABLE token_value_revisions, token_value_creation_baselines IN ACCESS EXCLUSIVE MODE;

DO $$
DECLARE
    trigger_state "char";
    expected_revisions bigint;
    expected_baselines bigint;
    changed bigint;
BEGIN
    SELECT tgenabled INTO STRICT trigger_state
    FROM pg_trigger
    WHERE tgrelid = 'token_value_revisions'::regclass
      AND tgname = 'token_value_revisions_touch_draft' AND NOT tgisinternal;

    -- Условия совпадают с TokenValueShape.canonical: только объекты и непустые
    -- строки. Числа/boolean, SQL NULL, JSON null, пустые строки и массивы не меняются.
    -- Тип текущего определения не ограничивает исторические значения.
    SELECT count(*) INTO expected_revisions FROM token_value_revisions
    WHERE jsonb_typeof(value) = 'object'
       OR (jsonb_typeof(value) = 'string' AND value <> '""'::jsonb);
    SELECT count(*) INTO expected_baselines FROM token_value_creation_baselines
    WHERE jsonb_typeof(value) = 'object'
       OR (jsonb_typeof(value) = 'string' AND value <> '""'::jsonb);

    -- Только этот BEFORE UPDATE-триггер запрещает UPDATE редакций. Триггеры
    -- учёта правок, сжатия, уведомлений и целостности работают на INSERT/DELETE;
    -- их и внешние ключи не отключаем. Метаданные строк не переписываем.
    ALTER TABLE token_value_revisions DISABLE TRIGGER token_value_revisions_touch_draft;

    UPDATE token_value_revisions SET value = jsonb_build_array(value)
    WHERE jsonb_typeof(value) = 'object'
       OR (jsonb_typeof(value) = 'string' AND value <> '""'::jsonb);
    GET DIAGNOSTICS changed = ROW_COUNT;
    IF changed <> expected_revisions THEN
        RAISE EXCEPTION 'Unexpected token value revision migration count: % != %', changed, expected_revisions;
    END IF;

    UPDATE token_value_creation_baselines SET value = jsonb_build_array(value)
    WHERE jsonb_typeof(value) = 'object'
       OR (jsonb_typeof(value) = 'string' AND value <> '""'::jsonb);
    GET DIAGNOSTICS changed = ROW_COUNT;
    IF changed <> expected_baselines THEN
        RAISE EXCEPTION 'Unexpected token value baseline migration count: % != %', changed, expected_baselines;
    END IF;

    -- Восстанавливаем именно исходное состояние, включая DISABLED/REPLICA/ALWAYS.
    -- При ошибке изменения данных и ALTER TABLE откатываются одной транзакцией.
    CASE trigger_state
        WHEN 'O' THEN ALTER TABLE token_value_revisions ENABLE TRIGGER token_value_revisions_touch_draft;
        WHEN 'R' THEN ALTER TABLE token_value_revisions ENABLE REPLICA TRIGGER token_value_revisions_touch_draft;
        WHEN 'A' THEN ALTER TABLE token_value_revisions ENABLE ALWAYS TRIGGER token_value_revisions_touch_draft;
        WHEN 'D' THEN NULL;
        ELSE RAISE EXCEPTION 'Unexpected token value trigger state: %', trigger_state;
    END CASE;
END
$$;
