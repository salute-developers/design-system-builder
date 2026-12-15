-- Значения сидов web-компонентов, которые в sdds-serv перекрыты другой вариацией или связанным компонентом, в
-- дизайн-системах, созданных на прежних сидах (change fix-web-qa-findings). Операции ниже — разница сидов `origin/dev`
-- 71e9226b5 и этого изменения:
-- - SegmentGroup: `groupFilledBackgroundColor` в `view` (текстовый токен). В sdds-serv его перекрывает
--   `filledBackground`, а генератор DS Builder применяет `view` последней, поэтому значение `filledBackground` не
--   действовало; удаление требует значений свойства в `filledBackground` той же конфигурации;
-- - Steps: `dividerColor` в `view` и шесть `completed*` в `itemView`. StepItem задаёт их на элементе каждого шага, поэтому
--   значения Steps не доходят до экрана.
--
-- Механизм тот же, что в V47 (для каждой не удалённой дизайн-системы с активным черновиком — редакции черновика):
-- - `variation` без нового значения: удаление строки и её платформенных поправок, если она совпадает с прежним сидом
--   (тот же токен, без `alpha` и цветовой поправки), у свойства и стиля нет значений состояний, у строки нет
--   действующей платформенной поправки (в отличие от V47: у прежнего сида поправок не было, её задал пользователь) и
--   у свойства в той же конфигурации есть значения в вариациях `require_values_in`;
-- - `property-variation`: удаление связи свойства с вариацией, если значений и пересечений свойства в ней не осталось
--   (связи не версионируются: это сразу видно и в опубликованных версиях).
-- Опубликованные версии не меняются; журнал ведут триггеры с автором `system`, пути журнала задаёт `ds.changed_paths`.
SET LOCAL lock_timeout = '5s';

CREATE TEMP TABLE v52_operations (
    kind text NOT NULL,
    component text NOT NULL,
    variation text,
    style text,
    styles jsonb,
    prop text NOT NULL,
    before_token text,
    before_value text,
    after_token text,
    after_value text,
    require_values_in text[]
) ON COMMIT DROP;

INSERT INTO v52_operations (kind, component, variation, style, styles, prop, before_token, before_value, after_token, after_value, require_values_in) VALUES
    ('variation', 'SegmentGroup', 'view', 'clear', NULL, 'groupFilledBackgroundColor', 'text.default.accent', NULL, NULL, NULL, ARRAY['filledBackground']::text[]),
    ('variation', 'SegmentGroup', 'view', 'filled', NULL, 'groupFilledBackgroundColor', 'text.default.accent', NULL, NULL, NULL, ARRAY['filledBackground']::text[]),
    ('variation', 'Steps', 'view', 'default', NULL, 'dividerColor', 'surface.default.solid-default', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'view', 'accent', NULL, 'dividerColor', 'surface.default.accent', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'default', NULL, 'completedIndicatorBackground', 'surface.default.solid-default', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'default', NULL, 'completedIndicatorColor', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'default', NULL, 'completedTitleColor', 'text.default.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'default', NULL, 'completedIndicatorBackgroundHover', 'surface.default.solid-default-hover', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'default', NULL, 'completedIndicatorColorHover', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'default', NULL, 'completedTitleColorHover', 'text.default.primary-hover', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'negative', NULL, 'completedIndicatorBackground', 'surface.default.solid-default', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'negative', NULL, 'completedIndicatorColor', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'negative', NULL, 'completedTitleColor', 'text.default.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'negative', NULL, 'completedIndicatorBackgroundHover', 'surface.default.solid-default-hover', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'negative', NULL, 'completedIndicatorColorHover', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'negative', NULL, 'completedTitleColorHover', 'text.default.primary-hover', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'warning', NULL, 'completedIndicatorBackground', 'surface.default.solid-default', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'warning', NULL, 'completedIndicatorColor', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'warning', NULL, 'completedTitleColor', 'text.default.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'warning', NULL, 'completedIndicatorBackgroundHover', 'surface.default.solid-default-hover', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'warning', NULL, 'completedIndicatorColorHover', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'warning', NULL, 'completedTitleColorHover', 'text.default.primary-hover', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'positive', NULL, 'completedIndicatorBackground', 'surface.default.solid-default', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'positive', NULL, 'completedIndicatorColor', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'positive', NULL, 'completedTitleColor', 'text.default.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'positive', NULL, 'completedIndicatorBackgroundHover', 'surface.default.solid-default-hover', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'positive', NULL, 'completedIndicatorColorHover', 'text.inverse.primary', NULL, NULL, NULL, NULL),
    ('variation', 'Steps', 'itemView', 'positive', NULL, 'completedTitleColorHover', 'text.default.primary-hover', NULL, NULL, NULL, NULL),
    ('property-variation', 'SegmentGroup', 'view', NULL, NULL, 'groupFilledBackgroundColor', NULL, NULL, NULL, NULL, NULL),
    ('property-variation', 'Steps', 'view', NULL, NULL, 'dividerColor', NULL, NULL, NULL, NULL, NULL),
    ('property-variation', 'Steps', 'itemView', NULL, NULL, 'completedIndicatorColor', NULL, NULL, NULL, NULL, NULL),
    ('property-variation', 'Steps', 'itemView', NULL, NULL, 'completedIndicatorColorHover', NULL, NULL, NULL, NULL, NULL),
    ('property-variation', 'Steps', 'itemView', NULL, NULL, 'completedIndicatorBackground', NULL, NULL, NULL, NULL, NULL),
    ('property-variation', 'Steps', 'itemView', NULL, NULL, 'completedIndicatorBackgroundHover', NULL, NULL, NULL, NULL, NULL),
    ('property-variation', 'Steps', 'itemView', NULL, NULL, 'completedTitleColor', NULL, NULL, NULL, NULL, NULL),
    ('property-variation', 'Steps', 'itemView', NULL, NULL, 'completedTitleColorHover', NULL, NULL, NULL, NULL, NULL);

-- Исключительная блокировка публикации каждой дизайн-системы с черновиком, в одном порядке, как у приложения. Черновики
-- определяются уже под блокировкой: при поэтапной выкладке прежний экземпляр мог опубликовать черновик раньше.
CREATE TEMP TABLE v52_locked ON COMMIT DROP AS
SELECT DISTINCT design_system_id AS ds FROM design_system_versions WHERE status = 'draft';
DO $$
DECLARE
    locked record;
BEGIN
    FOR locked IN SELECT ds FROM v52_locked ORDER BY ds LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended(locked.ds::text, 684313));
    END LOOP;
END
$$;

CREATE TEMP TABLE v52_drafts ON COMMIT DROP AS
SELECT boundary.design_system_id AS ds, boundary.id AS ver, boundary.sequence_number AS seq
FROM design_system_versions boundary
WHERE boundary.status = 'draft'
  AND boundary.design_system_id IN (SELECT ds FROM v52_locked)
  AND NOT COALESCE((
      SELECT revision.deleted FROM design_system_revisions revision
      WHERE revision.design_system_id = boundary.design_system_id
        AND revision.version_sequence_number <= boundary.sequence_number
      ORDER BY revision.version_sequence_number DESC LIMIT 1
  ), true);

-- Свойства web-компонентов из операций.
CREATE TEMP TABLE v52_properties ON COMMIT DROP AS
SELECT DISTINCT component.name AS component, component.id AS component_id, property.name AS prop,
       property.id AS property_id
FROM properties property
JOIN components component ON component.id = property.component_id AND component.platform = 'web'
JOIN v52_operations operation ON operation.component = component.name AND operation.prop = property.name;

CREATE TEMP TABLE v52_tokens (name text, id uuid) ON COMMIT DROP;
CREATE TEMP TABLE v52_styles (
    component_id uuid, variation text, variation_id uuid, style text, style_id uuid
) ON COMMIT DROP;
CREATE TEMP TABLE v52_appearances (component_id uuid, appearance_id uuid) ON COMMIT DROP;
CREATE TEMP TABLE v52_appearance_styles (appearance_id uuid, style_id uuid, rank integer) ON COMMIT DROP;
CREATE TEMP TABLE v52_adjustments (kind text, id uuid, value text, template text) ON COMMIT DROP;
CREATE TEMP TABLE v52_values (
    kind text, id uuid, component_id uuid, appearance_id uuid, style_id uuid, property_id uuid,
    token_id uuid, value text, alpha text, adjustment text, position integer, state_set_id uuid
) ON COMMIT DROP;
CREATE TEMP TABLE v52_combinations (id uuid, appearance_id uuid, property_id uuid) ON COMMIT DROP;
CREATE TEMP TABLE v52_writes (
    kind text, id uuid, token_id uuid, value text, alpha text, adjustment text, position integer,
    state_set_id uuid, paths text, removed boolean
) ON COMMIT DROP;
CREATE TEMP TABLE v52_new_combinations (
    id uuid, appearance_id uuid, property_id uuid, style_ids uuid[], combination_key text, value text, token_id uuid
) ON COMMIT DROP;

CREATE TEMP TABLE v52_declarations (
    id uuid, appearance_id uuid, combination_key text, style_ids uuid[], position integer
) ON COMMIT DROP;
CREATE TEMP TABLE v52_new_members (id uuid, combination_id uuid, style_id uuid) ON COMMIT DROP;
CREATE TEMP TABLE v52_declared_members (id uuid, declaration_id uuid, style_id uuid, position integer) ON COMMIT DROP;

DO $$
DECLARE
    draft record;
    write_paths text;
    empty_states constant uuid := '00000000-0000-4000-8000-0000000000ff';
BEGIN

    FOR draft IN SELECT * FROM v52_drafts ORDER BY ds LOOP
        -- Действующее состояние черновика.
        DELETE FROM v52_tokens;
        INSERT INTO v52_tokens
        SELECT latest.name, token.id
        FROM tokens token
        JOIN LATERAL (
            SELECT revision.name, revision.deleted FROM token_revisions revision
            WHERE revision.token_id = token.id AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) latest ON NOT latest.deleted
        WHERE token.design_system_id = draft.ds
          AND latest.name IN (
              SELECT before_token FROM v52_operations UNION SELECT after_token FROM v52_operations
          );

        DELETE FROM v52_styles;
        INSERT INTO v52_styles
        SELECT variation.component_id, variation_name.name, variation.id, style_name.name, style.id
        FROM variations variation
        JOIN LATERAL (
            SELECT revision.name, revision.deleted FROM variation_revisions revision
            WHERE revision.variation_id = variation.id AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) variation_name ON NOT variation_name.deleted
        JOIN styles style ON style.variation_id = variation.id
        JOIN LATERAL (
            SELECT revision.name, revision.deleted FROM style_revisions revision
            WHERE revision.style_id = style.id AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) style_name ON NOT style_name.deleted
        WHERE variation.design_system_id = draft.ds
          AND variation.component_id IN (SELECT component_id FROM v52_properties);

        DELETE FROM v52_appearances;
        INSERT INTO v52_appearances
        SELECT appearance.component_id, appearance.id
        FROM appearances appearance
        JOIN LATERAL (
            SELECT revision.deleted FROM appearance_revisions revision
            WHERE revision.appearance_id = appearance.id AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) latest ON NOT latest.deleted
        WHERE appearance.design_system_id = draft.ds
          AND appearance.component_id IN (SELECT component_id FROM v52_properties)
          -- Компонент не удалён из дизайн-системы: его конфигурации остаются, но связь помечена удалённой.
          AND EXISTS (
              SELECT 1 FROM design_system_components link
              JOIN LATERAL (
                  SELECT revision.deleted FROM design_system_component_revisions revision
                  WHERE revision.design_system_component_id = link.id
                    AND revision.version_sequence_number <= draft.seq
                  ORDER BY revision.version_sequence_number DESC LIMIT 1
              ) link_latest ON NOT link_latest.deleted
              WHERE link.design_system_id = draft.ds AND link.component_id = appearance.component_id
          );

        -- Стили, объявленные в каждой конфигурации.
        DELETE FROM v52_appearance_styles;
        INSERT INTO v52_appearance_styles
        SELECT axis.appearance_id, value_revision.style_id, axis_revision.position * 100000 + value_revision.position
        FROM appearance_variations axis
        JOIN LATERAL (
            SELECT * FROM appearance_variation_revisions revision
            WHERE revision.appearance_variation_id = axis.id AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) axis_revision ON NOT axis_revision.deleted
        JOIN appearance_variation_values axis_value ON axis_value.appearance_variation_id = axis.id
        JOIN LATERAL (
            SELECT * FROM appearance_variation_value_revisions revision
            WHERE revision.appearance_variation_value_id = axis_value.id
              AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) value_revision ON NOT value_revision.deleted
        WHERE axis.design_system_id = draft.ds
          AND axis.appearance_id IN (SELECT appearance_id FROM v52_appearances);

        DELETE FROM v52_values;
        INSERT INTO v52_values
        SELECT 'variation', entity.id, property.component_id, entity.appearance_id, entity.style_id,
               entity.property_id, latest.token_id, latest.value, latest.alpha, latest.adjustment,
               latest.position, latest.state_set_id
        FROM variation_property_values entity
        JOIN v52_properties property ON property.property_id = entity.property_id
        JOIN v52_appearances appearance ON appearance.appearance_id = entity.appearance_id
        JOIN LATERAL (
            SELECT * FROM variation_property_value_revisions revision
            WHERE revision.variation_property_value_id = entity.id
              AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) latest ON NOT latest.deleted
        WHERE entity.design_system_id = draft.ds
        UNION ALL
        SELECT 'invariant', entity.id, entity.component_id, entity.appearance_id, NULL,
               entity.property_id, latest.token_id, latest.value, latest.alpha, latest.adjustment,
               latest.position, latest.state_set_id
        FROM invariant_property_values entity
        JOIN v52_properties property ON property.property_id = entity.property_id
        JOIN v52_appearances appearance ON appearance.appearance_id = entity.appearance_id
        JOIN LATERAL (
            SELECT * FROM invariant_property_value_revisions revision
            WHERE revision.invariant_property_value_id = entity.id
              AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) latest ON NOT latest.deleted
        WHERE entity.design_system_id = draft.ds;

        DELETE FROM v52_combinations;
        INSERT INTO v52_combinations
        SELECT entity.id, entity.appearance_id, entity.property_id
        FROM style_combinations entity
        JOIN v52_properties property ON property.property_id = entity.property_id
        JOIN LATERAL (
            SELECT revision.deleted FROM style_combination_revisions revision
            WHERE revision.style_combination_id = entity.id AND revision.version_sequence_number <= draft.seq
            ORDER BY revision.version_sequence_number DESC LIMIT 1
        ) latest ON NOT latest.deleted
        WHERE entity.design_system_id = draft.ds;

        -- Строки значений, которые меняются или удаляются.
        DELETE FROM v52_writes;
        INSERT INTO v52_writes
        SELECT DISTINCT cur.kind, cur.id,
               CASE WHEN operation.after_value IS NULL AND operation.after_token IS NULL THEN cur.token_id
                    ELSE after_token.id END,
               CASE WHEN operation.after_value IS NULL AND operation.after_token IS NULL THEN cur.value
                    ELSE operation.after_value END,
               cur.alpha, cur.adjustment, cur.position, cur.state_set_id,
               CASE
                   WHEN operation.after_value IS NULL AND operation.after_token IS NULL THEN '/deleted'
                   ELSE concat_ws(',',
                       CASE WHEN cur.token_id IS DISTINCT FROM after_token.id THEN '/token_id' END,
                       CASE WHEN cur.value IS DISTINCT FROM operation.after_value THEN '/value' END)
               END,
               operation.after_value IS NULL AND operation.after_token IS NULL
        FROM v52_values cur
        JOIN v52_properties property ON property.property_id = cur.property_id
        LEFT JOIN v52_styles style ON style.style_id = cur.style_id
        JOIN v52_operations operation
          ON operation.kind = cur.kind AND operation.component = property.component
         AND operation.prop = property.prop
         AND (cur.kind = 'invariant' OR (operation.variation = style.variation AND operation.style = style.style))
        LEFT JOIN v52_tokens before_token ON before_token.name = operation.before_token
        LEFT JOIN v52_tokens after_token ON after_token.name = operation.after_token
        WHERE (operation.before_token IS NOT NULL OR operation.before_value IS NOT NULL)
          AND cur.state_set_id = empty_states AND cur.alpha IS NULL AND cur.adjustment IS NULL
          AND CASE
                  WHEN operation.before_token IS NOT NULL THEN cur.token_id = before_token.id
                  ELSE cur.token_id IS NULL AND cur.value = operation.before_value
              END
          -- Токена нового значения в дизайн-системе нет: строка остаётся как есть.
          AND (operation.after_token IS NULL OR after_token.id IS NOT NULL)
          -- Удаление: без значений состояний у свойства и стиля, со значениями в обязательных вариациях,
          -- без ссылок на стили вложенных компонентов.
          AND (operation.after_value IS NOT NULL OR operation.after_token IS NOT NULL OR (
              NOT EXISTS (
                  SELECT 1 FROM v52_values sibling
                  WHERE sibling.kind = cur.kind AND sibling.appearance_id = cur.appearance_id
                    AND sibling.style_id IS NOT DISTINCT FROM cur.style_id
                    AND sibling.property_id = cur.property_id AND sibling.state_set_id <> empty_states
              )
              AND NOT EXISTS (
                  SELECT 1 FROM unnest(COALESCE(operation.require_values_in, ARRAY[]::text[])) required(variation)
                  WHERE NOT EXISTS (
                      SELECT 1 FROM v52_values other
                      JOIN v52_styles other_style ON other_style.style_id = other.style_id
                      WHERE other.kind = 'variation' AND other.appearance_id = cur.appearance_id
                        AND other.property_id = cur.property_id AND other_style.variation = required.variation
                  )
              )
              AND NOT EXISTS (
                  SELECT 1 FROM component_style_reference_revisions reference
                  WHERE reference.design_system_id = draft.ds
                    AND (reference.variation_property_value_id = cur.id
                         OR reference.invariant_property_value_id = cur.id)
              )
              -- Без действующей платформенной поправки: у прежнего сида их не было, такую поправку задал пользователь.
              AND NOT EXISTS (
                  SELECT 1 FROM variation_platform_param_adjustments adjustment
                  JOIN LATERAL (
                      SELECT * FROM variation_platform_param_adjustment_revisions revision
                      WHERE revision.variation_platform_param_adjustment_id = adjustment.id
                        AND revision.version_sequence_number <= draft.seq
                      ORDER BY revision.version_sequence_number DESC LIMIT 1
                  ) latest ON NOT latest.deleted AND (latest.value IS NOT NULL OR latest.template IS NOT NULL)
                  WHERE cur.kind = 'variation' AND adjustment.vpv_id = cur.id
              )
              AND NOT EXISTS (
                  SELECT 1 FROM invariant_platform_param_adjustments adjustment
                  JOIN LATERAL (
                      SELECT * FROM invariant_platform_param_adjustment_revisions revision
                      WHERE revision.invariant_platform_param_adjustment_id = adjustment.id
                        AND revision.version_sequence_number <= draft.seq
                      ORDER BY revision.version_sequence_number DESC LIMIT 1
                  ) latest ON NOT latest.deleted AND (latest.value IS NOT NULL OR latest.template IS NOT NULL)
                  WHERE cur.kind = 'invariant' AND adjustment.ipv_id = cur.id
              )
          ));

        IF EXISTS (SELECT 1 FROM v52_writes) THEN
            -- Удаление: сначала платформенные поправки строки, потом сама строка. Действующие поправки читаются
            -- до удаления их редакций черновика, иначе поправка, созданная только в черновике, осталась бы без пометки.
            DELETE FROM v52_adjustments;
            INSERT INTO v52_adjustments
            SELECT 'variation', adjustment.id, latest.value, latest.template
            FROM variation_platform_param_adjustments adjustment
            JOIN LATERAL (
                SELECT * FROM variation_platform_param_adjustment_revisions revision
                WHERE revision.variation_platform_param_adjustment_id = adjustment.id
                  AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE adjustment.vpv_id IN (SELECT id FROM v52_writes WHERE removed AND kind = 'variation')
            UNION ALL
            SELECT 'invariant', adjustment.id, latest.value, latest.template
            FROM invariant_platform_param_adjustments adjustment
            JOIN LATERAL (
                SELECT * FROM invariant_platform_param_adjustment_revisions revision
                WHERE revision.invariant_platform_param_adjustment_id = adjustment.id
                  AND revision.version_sequence_number <= draft.seq
                ORDER BY revision.version_sequence_number DESC LIMIT 1
            ) latest ON NOT latest.deleted
            WHERE adjustment.ipv_id IN (SELECT id FROM v52_writes WHERE removed AND kind = 'invariant');
            DELETE FROM variation_platform_param_adjustment_revisions
            WHERE design_system_version_id = draft.ver
              AND variation_platform_param_adjustment_id IN (SELECT id FROM v52_adjustments WHERE kind = 'variation');
            DELETE FROM invariant_platform_param_adjustment_revisions
            WHERE design_system_version_id = draft.ver
              AND invariant_platform_param_adjustment_id IN (SELECT id FROM v52_adjustments WHERE kind = 'invariant');
            PERFORM set_config('ds.changed_paths', '/deleted', true);
            INSERT INTO variation_platform_param_adjustment_revisions (
                variation_platform_param_adjustment_id, design_system_id, design_system_version_id,
                version_sequence_number, value, template, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, value, template, true FROM v52_adjustments WHERE kind = 'variation';
            INSERT INTO invariant_platform_param_adjustment_revisions (
                invariant_platform_param_adjustment_id, design_system_id, design_system_version_id,
                version_sequence_number, value, template, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, value, template, true FROM v52_adjustments WHERE kind = 'invariant';

            DELETE FROM variation_property_value_revisions
            WHERE design_system_version_id = draft.ver
              AND variation_property_value_id IN (SELECT id FROM v52_writes WHERE kind = 'variation');
            DELETE FROM invariant_property_value_revisions
            WHERE design_system_version_id = draft.ver
              AND invariant_property_value_id IN (SELECT id FROM v52_writes WHERE kind = 'invariant');
            FOR write_paths IN SELECT DISTINCT paths FROM v52_writes ORDER BY paths LOOP
                PERFORM set_config('ds.changed_paths', write_paths, true);
                INSERT INTO variation_property_value_revisions (
                    variation_property_value_id, design_system_id, design_system_version_id,
                    version_sequence_number, token_id, value, alpha, adjustment, position, state_set_id, deleted
                )
                SELECT id, draft.ds, draft.ver, draft.seq, token_id, value, alpha, adjustment, position,
                       state_set_id, removed
                FROM v52_writes WHERE kind = 'variation' AND paths = write_paths;
                INSERT INTO invariant_property_value_revisions (
                    invariant_property_value_id, design_system_id, design_system_version_id,
                    version_sequence_number, token_id, value, alpha, adjustment, position, state_set_id, deleted
                )
                SELECT id, draft.ds, draft.ver, draft.seq, token_id, value, alpha, adjustment, position,
                       state_set_id, removed
                FROM v52_writes WHERE kind = 'invariant' AND paths = write_paths;
            END LOOP;
            DELETE FROM v52_values WHERE id IN (SELECT id FROM v52_writes WHERE removed);
        END IF;

        -- Связи свойства с вариацией без оставшихся значений и пересечений.
        DELETE FROM property_variations link
        USING v52_operations operation, v52_properties property, v52_styles style
        WHERE operation.kind = 'property-variation'
          AND property.component = operation.component AND property.prop = operation.prop
          AND style.component_id = property.component_id AND style.variation = operation.variation
          AND link.property_id = property.property_id AND link.variation_id = style.variation_id
          AND link.design_system_id = draft.ds
          AND NOT EXISTS (
              SELECT 1 FROM v52_values other
              JOIN v52_styles other_style ON other_style.style_id = other.style_id
              WHERE other.property_id = property.property_id AND other_style.variation_id = style.variation_id
          )
          AND NOT EXISTS (
              SELECT 1 FROM v52_combinations combination
              JOIN style_combination_members member ON member.combination_id = combination.id
              JOIN v52_styles member_style ON member_style.style_id = (
                  SELECT revision.style_id FROM style_combination_member_revisions revision
                  WHERE revision.style_combination_member_id = member.id
                    AND revision.version_sequence_number <= draft.seq
                  ORDER BY revision.version_sequence_number DESC LIMIT 1
              )
              WHERE combination.property_id = property.property_id
                AND member_style.variation_id = style.variation_id
          );

        -- Пересечения в конфигурациях, где у свойства их не было.
        DELETE FROM v52_new_combinations;
        INSERT INTO v52_new_combinations
        SELECT gen_random_uuid(), appearance.appearance_id, property.property_id, styles.ids,
               -- Ключ как у приложения: идентификаторы стилей в порядке java.util.UUID (знаковые половины).
               (SELECT string_agg(id::text, ',' ORDER BY
                    ('x' || substr(replace(id::text, '-', ''), 1, 16))::bit(64)::bigint,
                    ('x' || substr(replace(id::text, '-', ''), 17, 16))::bit(64)::bigint)
                FROM unnest(styles.ids) id),
               COALESCE(operation.after_value, ''), after_token.id
        FROM v52_operations operation
        JOIN v52_properties property
          ON property.component = operation.component AND property.prop = operation.prop
        JOIN v52_appearances appearance ON appearance.component_id = property.component_id
        LEFT JOIN v52_tokens after_token ON after_token.name = operation.after_token
        CROSS JOIN LATERAL (
            SELECT array_agg(style.style_id) AS ids, count(*) AS found
            FROM jsonb_each_text(operation.styles) wanted(variation, style_name)
            JOIN v52_styles style
              ON style.component_id = property.component_id AND style.variation = wanted.variation
             AND style.style = wanted.style_name
            JOIN v52_appearance_styles own
              ON own.appearance_id = appearance.appearance_id AND own.style_id = style.style_id
        ) styles
        WHERE operation.kind = 'combination'
          AND styles.found = (SELECT count(*) FROM jsonb_object_keys(operation.styles))
          AND (operation.after_token IS NULL OR after_token.id IS NOT NULL)
          AND NOT EXISTS (
              SELECT 1 FROM v52_combinations existing
              WHERE existing.appearance_id = appearance.appearance_id
                AND existing.property_id = property.property_id
          );

        IF EXISTS (SELECT 1 FROM v52_new_combinations) THEN
            INSERT INTO style_combinations (id, property_id, appearance_id, design_system_id)
            SELECT id, property_id, appearance_id, draft.ds FROM v52_new_combinations;
            PERFORM set_config('ds.changed_paths', '', true);
            INSERT INTO style_combination_revisions (
                style_combination_id, design_system_id, design_system_version_id, version_sequence_number,
                combination_key, value, token_id, alpha, adjustment, position, state_set_id, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, combination_key, value, token_id, NULL, NULL, 0,
                   empty_states, false
            FROM v52_new_combinations;
            DELETE FROM v52_new_members;
            INSERT INTO v52_new_members
            SELECT gen_random_uuid() AS id, combination.id AS combination_id, style_id
            FROM v52_new_combinations combination, unnest(combination.style_ids) style_id;
            INSERT INTO style_combination_members (id, combination_id, design_system_id)
            SELECT id, combination_id, draft.ds FROM v52_new_members;
            INSERT INTO style_combination_member_revisions (
                style_combination_member_id, design_system_id, design_system_version_id, version_sequence_number,
                style_id, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, style_id, false FROM v52_new_members;

            -- Объявленные пересечения конфигурации, как их пишет импорт конфига: одно на набор стилей, после уже
            -- объявленных, по порядку вариаций конфигурации и значений в них; участники — в порядке ключа.
            DELETE FROM v52_declarations;
            INSERT INTO v52_declarations
            WITH ranks AS (
                SELECT appearance_id, style_id, rank FROM v52_appearance_styles
            ), declared AS (
                SELECT entity.appearance_id, latest.combination_key, latest.position
                FROM appearance_combinations entity
                JOIN LATERAL (
                    SELECT * FROM appearance_combination_revisions revision
                    WHERE revision.appearance_combination_id = entity.id
                      AND revision.version_sequence_number <= draft.seq
                    ORDER BY revision.version_sequence_number DESC LIMIT 1
                ) latest ON NOT latest.deleted
                WHERE entity.design_system_id = draft.ds
            ), sets AS (
                SELECT DISTINCT ON (fresh.appearance_id, fresh.combination_key)
                       fresh.appearance_id, fresh.combination_key, fresh.style_ids,
                       (SELECT array_agg(ranks.rank ORDER BY ranks.rank)
                        FROM unnest(fresh.style_ids) member(style_id)
                        JOIN ranks ON ranks.appearance_id = fresh.appearance_id
                                  AND ranks.style_id = member.style_id) AS order_key
                FROM v52_new_combinations fresh
                WHERE NOT EXISTS (
                    SELECT 1 FROM declared
                    WHERE declared.appearance_id = fresh.appearance_id
                      AND declared.combination_key = fresh.combination_key
                )
            )
            SELECT gen_random_uuid() AS id, sets.appearance_id, sets.combination_key, sets.style_ids,
                   COALESCE((SELECT max(position) FROM declared WHERE declared.appearance_id = sets.appearance_id), -1)
                       + row_number() OVER (PARTITION BY sets.appearance_id ORDER BY sets.order_key) AS position
            FROM sets;
            INSERT INTO appearance_combinations (id, appearance_id, design_system_id)
            SELECT id, appearance_id, draft.ds FROM v52_declarations;
            INSERT INTO appearance_combination_revisions (
                appearance_combination_id, design_system_id, design_system_version_id, version_sequence_number,
                combination_key, position, authored_id, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, combination_key, position, NULL, false FROM v52_declarations;
            DELETE FROM v52_declared_members;
            INSERT INTO v52_declared_members
            SELECT gen_random_uuid() AS id, declaration.id AS declaration_id, member.style_id,
                   (member.ordinality - 1)::integer AS position
            FROM v52_declarations declaration,
                 unnest(string_to_array(declaration.combination_key, ',')::uuid[])
                     WITH ORDINALITY member(style_id, ordinality);
            INSERT INTO appearance_combination_members (id, appearance_combination_id, design_system_id)
            SELECT id, declaration_id, draft.ds FROM v52_declared_members;
            INSERT INTO appearance_combination_member_revisions (
                appearance_combination_member_id, design_system_id, design_system_version_id, version_sequence_number,
                style_id, position, deleted
            )
            SELECT id, draft.ds, draft.ver, draft.seq, style_id, position, false FROM v52_declared_members;
        END IF;
        PERFORM set_config('ds.changed_paths', '', true);
    END LOOP;
END
$$;
