-- Начальная привязка Core разрешена только в проверяемом окне наполнения новой ДС.
CREATE OR REPLACE FUNCTION protect_version_core_binding() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE boundary_id uuid;
BEGIN
    boundary_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.version_id ELSE NEW.version_id END;
    IF EXISTS (SELECT 1 FROM design_system_versions WHERE id = boundary_id AND status IS DISTINCT FROM 'draft') THEN
        IF TG_OP <> 'INSERT' OR NOT EXISTS (
            SELECT 1 FROM design_system_versions v WHERE v.id = boundary_id
              AND v.status = 'baseline' AND v.sequence_number = 0
              AND v.design_system_id::text = current_setting('ds.baseline_seed', true)
              AND NOT EXISTS (SELECT 1 FROM design_system_versions other
                              WHERE other.design_system_id = v.design_system_id AND other.id <> v.id)
        ) THEN
            RAISE EXCEPTION USING ERRCODE = '23514', MESSAGE = 'CORE_RELEASE_IMMUTABLE';
        END IF;
    END IF;
    IF TG_OP = 'UPDATE' AND (NEW.version_id, NEW.platform) IS DISTINCT FROM (OLD.version_id, OLD.platform) THEN
        RAISE EXCEPTION USING ERRCODE = '23514', MESSAGE = 'CORE_RELEASE_IMMUTABLE';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;
