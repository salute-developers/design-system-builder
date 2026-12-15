WITH scope AS NOT MATERIALIZED (
    SELECT ?::uuid AS owner, ?::uuid AS boundary, ?::bigint AS current_seq, ?::bigint AS previous_seq
), current_values AS MATERIALIZED (
    SELECT DISTINCT ON (r.token_value_id)
      r.token_value_id,r.palette_id,r.value,r.overridden,r.detached,r.deleted
    FROM token_value_revisions r CROSS JOIN scope s
    WHERE r.design_system_id=s.owner AND r.version_sequence_number>s.previous_seq
      AND r.version_sequence_number<=s.current_seq
    ORDER BY r.token_value_id,r.version_sequence_number DESC
), previous_values AS NOT MATERIALIZED (
    SELECT DISTINCT ON (r.token_value_id)
      r.token_value_id,r.palette_id,r.value,r.overridden,r.detached,r.deleted
    FROM token_value_revisions r
    JOIN current_values c ON c.token_value_id=r.token_value_id CROSS JOIN scope s
    WHERE r.design_system_id=s.owner AND r.version_sequence_number<=s.previous_seq
    ORDER BY r.token_value_id,r.version_sequence_number DESC
), previous_tenants AS MATERIALIZED (
    SELECT DISTINCT ON (r.tenant_id) r.tenant_id,r.deleted FROM tenant_revisions r CROSS JOIN scope s
    WHERE r.design_system_id=s.owner AND r.version_sequence_number<=s.previous_seq
    ORDER BY r.tenant_id,r.version_sequence_number DESC
), current_tenants AS MATERIALIZED (
    SELECT DISTINCT ON (r.tenant_id) r.tenant_id,r.deleted FROM tenant_revisions r CROSS JOIN scope s
    WHERE r.design_system_id=s.owner AND r.version_sequence_number<=s.current_seq
    ORDER BY r.tenant_id,r.version_sequence_number DESC
), new_tenants AS MATERIALIZED (
    SELECT c.tenant_id FROM current_tenants c LEFT JOIN previous_tenants p USING(tenant_id)
    WHERE NOT c.deleted AND (p.tenant_id IS NULL OR p.deleted)
), token_types AS NOT MATERIALIZED (
    SELECT DISTINCT ON (r.token_id) r.token_id,r.type FROM token_revisions r CROSS JOIN scope s
    WHERE r.design_system_id=s.owner AND r.version_sequence_number<=s.current_seq
      AND r.token_id IN (
        SELECT v.token_id FROM token_values v JOIN current_values c ON c.token_value_id=v.id
        WHERE v.design_system_id=s.owner
      )
    ORDER BY r.token_id,r.version_sequence_number DESC
), raw AS NOT MATERIALIZED (
    SELECT t.type::text AS token_type,e.journal_action_id AS action_id,COALESCE(e.revision,0)>0 AS tracked,
      v.platform,v.mode,
      COALESCE(NOT p.deleted,false) AS previous_exists,
      n.tenant_id IS NOT NULL AND COALESCE(NOT c.deleted,false) AND b.token_value_id IS NOT NULL AS baseline_exists,
      COALESCE(NOT c.deleted,false) AS after_exists,
      p.value AS p_value,b.value AS b_value,c.value AS c_value,
      p.palette_id AS p_palette_id,b.palette_id AS b_palette_id,c.palette_id AS c_palette_id,
      p.overridden AS p_overridden,b.overridden AS b_overridden,c.overridden AS c_overridden,
      p.detached AS p_detached,b.detached AS b_detached,c.detached AS c_detached
    FROM current_values c JOIN token_values v ON v.id=c.token_value_id CROSS JOIN scope s
    LEFT JOIN previous_values p ON p.token_value_id=v.id
    LEFT JOIN new_tenants n ON n.tenant_id=v.tenant_id
    LEFT JOIN token_value_creation_baselines b ON b.token_value_id=v.id
      AND b.design_system_version_id=s.boundary AND b.design_system_id=s.owner
    LEFT JOIN token_types t ON t.token_id=v.token_id
    LEFT JOIN entity_edit_states e ON e.design_system_version_id=s.boundary
      AND e.entity_type='token-value' AND e.entity_id=v.id
    WHERE v.design_system_id=s.owner
), effective AS NOT MATERIALIZED (
    SELECT token_type,action_id,tracked,platform,mode,previous_exists OR baseline_exists AS before_exists,after_exists,
      CASE WHEN previous_exists THEN COALESCE(p_value::text,'null') WHEN baseline_exists THEN COALESCE(b_value::text,'null') END AS before_value,
      CASE WHEN after_exists THEN COALESCE(c_value::text,'null') END AS after_value,
      CASE WHEN previous_exists THEN p_palette_id WHEN baseline_exists THEN b_palette_id END AS before_palette_id,
      CASE WHEN after_exists THEN c_palette_id END AS after_palette_id,
      CASE WHEN previous_exists THEN p_overridden WHEN baseline_exists THEN b_overridden END AS before_overridden,
      CASE WHEN after_exists THEN c_overridden END AS after_overridden,
      CASE WHEN previous_exists THEN p_detached WHEN baseline_exists THEN b_detached END AS before_detached,
      CASE WHEN after_exists THEN c_detached END AS after_detached
    FROM raw
), summary_keys AS NOT MATERIALIZED (
    -- После точной проверки видимости пакетам нужны только группа, источник и учёт редакций.
    -- Значения остаются ключами только для самостоятельных отображаемых параметров.
    SELECT token_type,action_id,tracked,
      CASE WHEN action_id IS NULL THEN platform END AS platform,
      CASE WHEN action_id IS NULL THEN mode END AS mode,
      CASE WHEN action_id IS NULL THEN before_exists END AS before_exists,
      CASE WHEN action_id IS NULL THEN after_exists END AS after_exists,
      CASE WHEN action_id IS NULL THEN before_value END AS before_value,
      CASE WHEN action_id IS NULL THEN after_value END AS after_value,
      CASE WHEN action_id IS NULL THEN before_palette_id END AS before_palette_id,
      CASE WHEN action_id IS NULL THEN after_palette_id END AS after_palette_id,
      CASE WHEN action_id IS NULL THEN before_overridden END AS before_overridden,
      CASE WHEN action_id IS NULL THEN after_overridden END AS after_overridden,
      CASE WHEN action_id IS NULL THEN before_detached END AS before_detached,
      CASE WHEN action_id IS NULL THEN after_detached END AS after_detached
    FROM effective
    WHERE before_exists IS DISTINCT FROM after_exists OR ROW(before_value,before_palette_id,before_overridden,before_detached) IS DISTINCT FROM ROW(after_value,after_palette_id,after_overridden,after_detached)
), folded AS (
    SELECT token_type,action_id,platform,mode,before_exists,after_exists,before_value,after_value,before_palette_id,after_palette_id,before_overridden,after_overridden,before_detached,after_detached,count(*) AS amount,bool_and(tracked) AS tracked
    FROM summary_keys
    GROUP BY token_type,action_id,platform,mode,before_exists,after_exists,before_value,after_value,before_palette_id,after_palette_id,before_overridden,after_overridden,before_detached,after_detached
)
SELECT token_type,action_id,amount,tracked,
    CASE WHEN before_exists THEN jsonb_build_object('value',before_value::jsonb,'palette_id',before_palette_id,'overridden',before_overridden,'detached',before_detached,'platform',platform,'mode',mode) END::text AS before_value,
    CASE WHEN after_exists THEN jsonb_build_object('value',after_value::jsonb,'palette_id',after_palette_id,'overridden',after_overridden,'detached',after_detached,'platform',platform,'mode',mode) END::text AS after_value
FROM folded
