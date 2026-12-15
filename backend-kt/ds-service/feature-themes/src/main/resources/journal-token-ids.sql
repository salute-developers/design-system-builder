WITH scope AS NOT MATERIALIZED (
    SELECT ?::uuid AS owner, ?::uuid AS boundary, ?::bigint AS current_seq, ?::bigint AS previous_seq, ?::uuid AS tenant
), current_values AS MATERIALIZED (
    SELECT DISTINCT ON (r.token_value_id)
      r.token_value_id,r.palette_id,r.value,r.overridden,r.detached,r.deleted
    FROM token_value_revisions r JOIN token_values entity ON entity.id=r.token_value_id CROSS JOIN scope s
    WHERE (s.tenant IS NULL OR entity.tenant_id=s.tenant) AND r.design_system_id=s.owner AND r.version_sequence_number>s.previous_seq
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
), raw AS NOT MATERIALIZED (
    SELECT v.token_id,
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
    WHERE v.design_system_id=s.owner
), effective AS NOT MATERIALIZED (
    SELECT token_id,previous_exists,previous_exists OR baseline_exists AS before_exists,after_exists,
      CASE WHEN previous_exists THEN COALESCE(p_value,'null'::jsonb) WHEN baseline_exists THEN COALESCE(b_value,'null'::jsonb) END AS before_value,
      CASE WHEN after_exists THEN COALESCE(c_value,'null'::jsonb) END AS after_value,
      CASE WHEN previous_exists THEN p_palette_id WHEN baseline_exists THEN b_palette_id END AS before_palette_id,
      CASE WHEN after_exists THEN c_palette_id END AS after_palette_id,
      CASE WHEN previous_exists THEN p_overridden WHEN baseline_exists THEN b_overridden END AS before_overridden,
      CASE WHEN after_exists THEN c_overridden END AS after_overridden,
      CASE WHEN previous_exists THEN p_detached WHEN baseline_exists THEN b_detached END AS before_detached,
      CASE WHEN after_exists THEN c_detached END AS after_detached
    FROM raw
)
SELECT DISTINCT token_id FROM effective
WHERE before_exists IS DISTINCT FROM after_exists
   OR CASE WHEN previous_exists THEN
        ROW(before_value,before_palette_id,before_overridden,before_detached)
        IS DISTINCT FROM ROW(after_value,after_palette_id,after_overridden,after_detached)
      ELSE
        ROW(before_value::text,before_palette_id,before_overridden,before_detached)
        IS DISTINCT FROM ROW(after_value::text,after_palette_id,after_overridden,after_detached)
      END
