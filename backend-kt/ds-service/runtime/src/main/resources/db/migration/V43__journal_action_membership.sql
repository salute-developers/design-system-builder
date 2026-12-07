CREATE TABLE journal_actions (
    design_system_version_id uuid NOT NULL REFERENCES design_system_versions(id) ON DELETE CASCADE,
    action_id uuid NOT NULL,
    journal_action_key text GENERATED ALWAYS AS ('g_' || action_id::text) STORED,
    revision bigint NOT NULL DEFAULT txid_current(),
    created_at timestamp NOT NULL DEFAULT now(),
    PRIMARY KEY (design_system_version_id, action_id)
);

ALTER TABLE entity_edit_states ADD COLUMN journal_action_id uuid;
ALTER TABLE entity_edit_states ADD COLUMN journal_subject_key text
    GENERATED ALWAYS AS ('s_' || entity_type || '_' || entity_id::text || '_') STORED;
ALTER TABLE entity_edit_states ADD CONSTRAINT entity_edit_states_journal_action_fk
    FOREIGN KEY (design_system_version_id, journal_action_id)
    REFERENCES journal_actions(design_system_version_id, action_id);

CREATE INDEX entity_edit_states_journal_action_idx
    ON entity_edit_states(design_system_version_id, journal_action_id, entity_type, entity_id)
    WHERE journal_action_id IS NOT NULL;

CREATE INDEX journal_actions_page_idx
    ON journal_actions(design_system_version_id, created_at DESC, journal_action_key DESC);
CREATE INDEX entity_edit_states_journal_page_idx
    ON entity_edit_states(design_system_version_id, updated_at DESC, journal_subject_key DESC)
    WHERE journal_action_id IS NULL AND revision > 0;

-- Нулевое состояние создаётся при блокировке и само по себе изменением не является.
-- Все предметные INSERT/UPDATE/DELETE ревизий продолжают использовать общий учёт редакций.
CREATE FUNCTION track_journal_action_membership()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    action uuid;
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
    IF action IS NOT NULL THEN
        INSERT INTO journal_actions(design_system_version_id, action_id)
        VALUES (NEW.design_system_version_id, action)
        ON CONFLICT (design_system_version_id, action_id)
        DO UPDATE SET revision = EXCLUDED.revision
        WHERE journal_actions.revision <> EXCLUDED.revision;
        NEW.updated_at := now();
    END IF;
    NEW.journal_action_id := action;
    RETURN NEW;
END;
$$;

CREATE TRIGGER entity_edit_states_journal_action
    BEFORE INSERT OR UPDATE OR DELETE ON entity_edit_states
    FOR EACH ROW EXECUTE FUNCTION track_journal_action_membership();

-- Оформление и его ось ссылаются друг на друга. При отмене созданного пакета
-- обе стороны удаляются в одной транзакции; целостность проверяется после пакета.
ALTER TABLE appearance_revisions
    ALTER CONSTRAINT ar_root_axis_fk DEFERRABLE INITIALLY DEFERRED,
    ALTER CONSTRAINT ar_color_axis_fk DEFERRABLE INITIALLY DEFERRED;
