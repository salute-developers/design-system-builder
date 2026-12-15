-- Устойчивая связь создания заполняется только предметной командой, без восстановления старой истории.
ALTER TABLE entity_edit_states ADD COLUMN creation_action_id uuid;
ALTER TABLE entity_edit_states ADD CONSTRAINT entity_edit_states_creation_action_fk
    FOREIGN KEY (design_system_version_id, creation_action_id)
    REFERENCES journal_actions(design_system_version_id, action_id);

-- Единые часы группы для первой страницы, индексного продолжения и проверки курсора.
ALTER TABLE journal_actions ADD COLUMN changed_at timestamp NOT NULL DEFAULT now();
UPDATE journal_actions actions SET changed_at = COALESCE(
    (SELECT max(edits.updated_at) FROM entity_edit_states edits
     WHERE edits.design_system_version_id = actions.design_system_version_id
       AND edits.journal_action_id = actions.action_id),
    actions.created_at
);
DROP INDEX journal_actions_page_idx;
CREATE INDEX journal_actions_page_idx
    ON journal_actions(design_system_version_id, changed_at DESC, journal_action_key DESC);

CREATE OR REPLACE FUNCTION track_journal_action_membership()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    action uuid;
    creation_action uuid;
    subject_type text;
    subject_id uuid;
    boundary_id uuid;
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
        UPDATE journal_actions SET revision = txid_current(), changed_at = now()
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
        UPDATE journal_actions actions SET revision = txid_current(), changed_at = now()
        WHERE actions.design_system_version_id = boundary_id AND actions.revision <> txid_current()
          AND actions.action_id IN (
              SELECT edits.journal_action_id FROM tenant_palette_steps step
              JOIN entity_edit_states edits ON edits.design_system_version_id = boundary_id
                AND edits.entity_type = 'palette-ramp' AND edits.entity_id = step.ramp_id
              WHERE step.id = subject_id AND edits.journal_action_id IS NOT NULL
          );
    ELSIF subject_type = 'palette-ramp' THEN
        UPDATE journal_actions actions SET revision = txid_current(), changed_at = now()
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
    IF action IS NOT NULL THEN
        INSERT INTO journal_actions(design_system_version_id, action_id, origins)
        VALUES (NEW.design_system_version_id, action,
            COALESCE(NULLIF(current_setting('ds.journal_origins', true), ''), '[]')::jsonb)
        ON CONFLICT (design_system_version_id, action_id)
        DO UPDATE SET revision = EXCLUDED.revision, changed_at = EXCLUDED.changed_at,
            origins = CASE WHEN journal_actions.origins @> EXCLUDED.origins THEN journal_actions.origins
                ELSE (SELECT jsonb_agg(DISTINCT value)
                    FROM jsonb_array_elements(journal_actions.origins || EXCLUDED.origins)) END
        WHERE journal_actions.revision <> EXCLUDED.revision
            OR NOT journal_actions.origins @> EXCLUDED.origins;
        NEW.updated_at := now();
    END IF;
    NEW.journal_action_id := action;
    RETURN NEW;
END;
$$;
