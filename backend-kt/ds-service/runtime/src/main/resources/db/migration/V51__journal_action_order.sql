-- Снятие участника и изменение зависимости инвалидируют пакет, но не являются его новой правкой.
-- Время меняется только у фактического получателя записи в конце триггера.
UPDATE journal_actions actions SET changed_at = COALESCE(
    (SELECT max(edits.updated_at) FROM entity_edit_states edits
     WHERE edits.design_system_version_id=actions.design_system_version_id
       AND edits.journal_action_id=actions.action_id), actions.created_at
);

-- Одни часы команды фиксируются при первой предметной записи, а не при BEGIN.
-- Локальная настройка сбрасывается PostgreSQL после COMMIT/ROLLBACK; fanout не обновляет индекс на каждой строке.
CREATE FUNCTION journal_command_time() RETURNS timestamp LANGUAGE plpgsql VOLATILE AS $$
DECLARE
    written_at timestamp;
BEGIN
    written_at := nullif(current_setting('ds.journal_written_at', true), '')::timestamp;
    IF written_at IS NULL THEN
        written_at := clock_timestamp()::timestamp;
        PERFORM set_config('ds.journal_written_at', written_at::text, true);
    END IF;
    RETURN written_at;
END;
$$;

CREATE OR REPLACE FUNCTION track_journal_action_membership()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    action uuid;
    creation_action uuid;
    subject_type text;
    subject_id uuid;
    boundary_id uuid;
    written_at timestamp;
BEGIN
    IF TG_OP = 'INSERT' AND NEW.revision = 0 THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.revision = OLD.revision THEN
        RETURN NEW;
    END IF;
    -- Только команда отмены группы включает временный сбор побочных адресов.
    -- Обычная запись не создаёт таблиц и не читает журнал.
    IF TG_OP <> 'INSERT'
       AND nullif(current_setting('ds.journal_revert_guard', true), '') IS NOT NULL
       AND OLD.journal_action_id IS DISTINCT FROM
           current_setting('ds.journal_revert_guard', true)::uuid THEN
        INSERT INTO pg_temp.journal_revert_touched(design_system_version_id, entity_type, entity_id)
        VALUES (OLD.design_system_version_id, OLD.entity_type, OLD.entity_id)
        ON CONFLICT DO NOTHING;
    END IF;
    IF TG_OP <> 'INSERT' AND OLD.journal_action_id IS NOT NULL THEN
        UPDATE journal_actions SET revision = txid_current()
        WHERE design_system_version_id = OLD.design_system_version_id
          AND action_id = OLD.journal_action_id AND revision <> txid_current();
    END IF;
    -- Проекция перестроенной растяжки и ручных ступеней зависит от обеих сторон.
    -- Инвалидируем только связанные группы, не меняя принадлежность их адресов.
    subject_type := CASE WHEN TG_OP = 'DELETE' THEN OLD.entity_type ELSE NEW.entity_type END;
    subject_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.entity_id ELSE NEW.entity_id END;
    boundary_id := CASE WHEN TG_OP = 'DELETE'
        THEN OLD.design_system_version_id ELSE NEW.design_system_version_id END;
    IF subject_type = 'palette-step' THEN
        UPDATE journal_actions actions SET revision = txid_current()
        WHERE actions.design_system_version_id = boundary_id AND actions.revision <> txid_current()
          AND actions.action_id IN (
              SELECT edits.journal_action_id FROM tenant_palette_steps step
              JOIN entity_edit_states edits ON edits.design_system_version_id = boundary_id
                AND edits.entity_type = 'palette-ramp' AND edits.entity_id = step.ramp_id
              WHERE step.id = subject_id AND edits.journal_action_id IS NOT NULL
          );
    ELSIF subject_type = 'palette-ramp' THEN
        UPDATE journal_actions actions SET revision = txid_current()
        WHERE actions.design_system_version_id = boundary_id AND actions.revision <> txid_current()
          AND actions.action_id IN (
              SELECT edits.journal_action_id FROM tenant_palette_steps step
              JOIN entity_edit_states edits ON edits.design_system_version_id = boundary_id
                AND edits.entity_type = 'palette-step' AND edits.entity_id = step.id
              WHERE step.ramp_id = subject_id AND edits.journal_action_id IS NOT NULL
          );
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    action := CASE WHEN NEW.revision > 0
        THEN nullif(current_setting('ds.journal_action_id', true), '')::uuid END;
    -- Только явно выбранное предметной командой семейство; общий пакетный API не перегруппировывается.
    IF subject_type IN ('token', 'token-value')
       AND nullif(current_setting('ds.journal_creation_tokens', true), '') IS NOT NULL THEN
        SELECT edits.creation_action_id INTO creation_action
        FROM entity_edit_states edits
        WHERE edits.design_system_version_id = boundary_id AND edits.entity_type = 'token'
          AND edits.entity_id = CASE WHEN subject_type = 'token' THEN subject_id
              ELSE (SELECT token_id FROM token_values WHERE id = subject_id) END
          AND edits.entity_id = ANY(current_setting('ds.journal_creation_tokens')::uuid[]);
        action := COALESCE(creation_action, action);
    END IF;
    written_at := journal_command_time();
    IF action IS NOT NULL THEN
        INSERT INTO journal_actions(design_system_version_id, action_id, changed_at, origins)
        VALUES (NEW.design_system_version_id, action, written_at,
            COALESCE(NULLIF(current_setting('ds.journal_origins', true), ''), '[]')::jsonb)
        ON CONFLICT (design_system_version_id, action_id)
        DO UPDATE SET revision = EXCLUDED.revision, changed_at = EXCLUDED.changed_at,
            origins = CASE WHEN journal_actions.origins @> EXCLUDED.origins THEN journal_actions.origins
                ELSE (SELECT jsonb_agg(DISTINCT value)
                    FROM jsonb_array_elements(journal_actions.origins || EXCLUDED.origins)) END
        WHERE journal_actions.revision <> EXCLUDED.revision
            OR journal_actions.changed_at IS DISTINCT FROM EXCLUDED.changed_at
            OR NOT journal_actions.origins @> EXCLUDED.origins;
    END IF;
    NEW.updated_at := written_at;
    NEW.journal_action_id := action;
    RETURN NEW;
END;
$$;
