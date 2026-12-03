-- Значения цветовых токенов, записанные прежним клиентским генератором темы, приводятся к правилам проверки записи.
-- Генератор при переносе из plasma потерял `- 1` в прозрачности ссылки: вместо `[0.2]` и `[0.28]` записывал
-- `toPrecision(2)` от `1 + 0.2` и `1 + 0.28`, то есть `[1.2]` и `[1.3]`. Стопы web-градиентов он записывал в
-- `rgb()`/`rgba()`, а грамматика web-градиента принимает только HEX и ссылки. Такие значения не проходят
-- `PUT /tenants/{id}/token-values`, поэтому экспорт этих дизайн-систем не импортировался.
--
-- Прозрачность меняется по таблице (`1.2` → `0.2`, `1.3` → `0.28`); любая другая прозрачность больше 1 останавливает
-- миграцию. В web-значениях `rgb(r, g, b)` → `#RRGGBB`, `rgba(r, g, b, a)` → `#RRGGBBAA`: альфа `a * 255` округляется
-- по правилам JavaScript (`floor(x + 0.5)` в `double precision`, как `PaletteColors.jsRound`). Канал вне 0–255,
-- альфа больше 1 и оставшийся после замены `rgb(` останавливают миграцию.
--
-- Значения лежат только в редакциях; черновик и опубликованные версии читают одни и те же строки, поэтому правка
-- на месте исправляет все границы. Журнал, ревизия черновика и состояния правки не меняются: на UPDATE реагирует
-- только `*_touch_draft`, он отключается на время миграции (как в V15 и V25). Сторожи `*_seed_guard_*` срабатывают
-- только при установленном `ds.baseline_seed`. Прежние значения — в v34_legacy_theme_value_backup.
--
-- TODO: удалить v34_legacy_theme_value_backup отдельной миграцией, когда V34 применена на prod.
SET LOCAL lock_timeout = '5s';

CREATE TABLE v34_legacy_theme_value_backup (
    id bigserial PRIMARY KEY,
    source_table text NOT NULL
        CHECK (source_table IN ('token_value_revisions', 'token_value_creation_baselines')),
    row_id uuid NOT NULL,
    design_system_version_id uuid NOT NULL,
    previous_value jsonb NOT NULL,
    backed_up_at timestamp NOT NULL DEFAULT now()
);

-- Прозрачность ссылки `[type.shade.step][o]` сравнивается числом: `[1]`, `[1.0]` допустимы и не меняются.
CREATE FUNCTION v34_fix_opacity(raw text) RETURNS text
LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE
    opacity text;
BEGIN
    FOR opacity IN SELECT match[1] FROM regexp_matches(raw, '\]\[([0-9]+(?:\.[0-9]+)?)\]', 'g') AS match LOOP
        IF opacity::numeric > 1 AND opacity NOT IN ('1.2', '1.3') THEN
            RAISE EXCEPTION 'V34: неизвестная прозрачность [%] в значении %', opacity, raw;
        END IF;
    END LOOP;
    RETURN replace(replace(raw, '][1.2]', '][0.2]'), '][1.3]', '][0.28]');
END
$$;

CREATE FUNCTION v34_hex_byte(channel integer, raw text) RETURNS text
LANGUAGE plpgsql IMMUTABLE STRICT AS $$
BEGIN
    IF channel NOT BETWEEN 0 AND 255 THEN
        RAISE EXCEPTION 'V34: канал % вне 0–255 в значении %', channel, raw;
    END IF;
    RETURN lpad(upper(to_hex(channel)), 2, '0');
END
$$;

CREATE FUNCTION v34_rgb_to_hex(raw text) RETURNS text
LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE
    pattern constant text :=
        'rgba?\(\s*([0-9]{1,3})\s*,\s*([0-9]{1,3})\s*,\s*([0-9]{1,3})\s*(?:,\s*([0-9]*\.?[0-9]+)\s*)?\)';
    match text[];
    alpha double precision;
    hex text;
    fixed text := raw;
BEGIN
    LOOP
        match := regexp_match(fixed, pattern);
        EXIT WHEN match IS NULL;
        hex := '#' || v34_hex_byte(match[1]::integer, raw) || v34_hex_byte(match[2]::integer, raw)
            || v34_hex_byte(match[3]::integer, raw);
        IF match[4] IS NOT NULL THEN
            alpha := match[4]::double precision;
            IF alpha > 1 THEN
                RAISE EXCEPTION 'V34: альфа % вне 0–1 в значении %', match[4], raw;
            END IF;
            hex := hex || v34_hex_byte(floor(alpha * 255 + 0.5)::integer, raw);
        END IF;
        -- Без флага `g` заменяется только первое вхождение — то, что разобрано выше.
        fixed := regexp_replace(fixed, pattern, hex);
    END LOOP;
    IF fixed ~* 'rgba?\(' THEN
        RAISE EXCEPTION 'V34: rgb() не переведён в HEX в значении %', raw;
    END IF;
    RETURN fixed;
END
$$;

CREATE FUNCTION v34_fix_value(value jsonb, platform text) RETURNS jsonb
LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    fixed text;
BEGIN
    IF value IS NULL THEN
        RETURN NULL;
    END IF;
    fixed := v34_fix_opacity(value::text);
    IF platform = 'web' THEN
        fixed := v34_rgb_to_hex(fixed);
    END IF;
    RETURN fixed::jsonb;
END
$$;

-- Строки опубликованных и исходных границ неизменяемы для приложения; правка на месте только на время миграции.
ALTER TABLE token_value_revisions DISABLE TRIGGER token_value_revisions_touch_draft;

WITH target AS (
    SELECT revision.id, revision.design_system_version_id, revision.value,
           v34_fix_value(revision.value, token_value.platform::text) AS next
    FROM token_value_revisions revision
    JOIN token_values token_value ON token_value.id = revision.token_value_id
    WHERE revision.value::text ~ '\]\[[0-9]' OR revision.value::text ~* 'rgba?\('
), changed AS (
    UPDATE token_value_revisions revision
    SET value = target.next
    FROM target
    WHERE revision.id = target.id AND revision.value IS DISTINCT FROM target.next
    RETURNING revision.id, target.design_system_version_id, target.value
)
INSERT INTO v34_legacy_theme_value_backup (source_table, row_id, design_system_version_id, previous_value)
SELECT 'token_value_revisions', id, design_system_version_id, value FROM changed;

ALTER TABLE token_value_revisions ENABLE TRIGGER token_value_revisions_touch_draft;

-- Основа создания темы в черновике сравнивается журналом с текущими значениями и приводится по тем же правилам,
-- иначе правка редакций дала бы в журнале записи новых тем. Ключ составной, поэтому row_id — token_value_id.
WITH target AS (
    SELECT baseline.design_system_version_id, baseline.token_value_id, baseline.value,
           v34_fix_value(baseline.value, token_value.platform::text) AS next
    FROM token_value_creation_baselines baseline
    JOIN token_values token_value ON token_value.id = baseline.token_value_id
    WHERE baseline.value::text ~ '\]\[[0-9]' OR baseline.value::text ~* 'rgba?\('
), changed AS (
    UPDATE token_value_creation_baselines baseline
    SET value = target.next
    FROM target
    WHERE baseline.design_system_version_id = target.design_system_version_id
      AND baseline.token_value_id = target.token_value_id
      AND baseline.value IS DISTINCT FROM target.next
    RETURNING baseline.token_value_id, baseline.design_system_version_id, target.value
)
INSERT INTO v34_legacy_theme_value_backup (source_table, row_id, design_system_version_id, previous_value)
SELECT 'token_value_creation_baselines', token_value_id, design_system_version_id, value FROM changed;

DROP FUNCTION v34_fix_value(jsonb, text);
DROP FUNCTION v34_rgb_to_hex(text);
DROP FUNCTION v34_hex_byte(integer, text);
DROP FUNCTION v34_fix_opacity(text);
