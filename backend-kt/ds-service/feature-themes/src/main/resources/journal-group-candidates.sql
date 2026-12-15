WITH scope AS NOT MATERIALIZED (
    SELECT ?::uuid AS owner, ?::uuid AS boundary, ?::bigint AS current_seq,
           ?::bigint AS previous_seq, ?::uuid AS tenant, ?::uuid AS after_id,
           ?::uuid AS action_id, ?::text AS token_type, ?::integer AS page_limit
), changed AS NOT MATERIALIZED (
    SELECT edits.entity_id AS token_value_id FROM entity_edit_states edits CROSS JOIN scope
    WHERE edits.design_system_version_id=scope.boundary AND edits.journal_action_id=scope.action_id
      AND edits.entity_type='token-value'
      AND edits.entity_id >= COALESCE(scope.after_id, '00000000-0000-0000-0000-000000000000'::uuid)
      AND (scope.after_id IS NULL OR edits.entity_id>scope.after_id)
), new_tenants AS MATERIALIZED (
    SELECT entity.id FROM tenants entity CROSS JOIN scope
    LEFT JOIN LATERAL (
        SELECT tenant_id, deleted FROM tenant_revisions revision
        WHERE revision.tenant_id = entity.id AND revision.version_sequence_number <= scope.previous_seq
        ORDER BY revision.version_sequence_number DESC LIMIT 1
    ) previous ON true
    JOIN LATERAL (
        SELECT tenant_id, deleted FROM tenant_revisions revision
        WHERE revision.tenant_id = entity.id AND revision.version_sequence_number <= scope.current_seq
        ORDER BY revision.version_sequence_number DESC LIMIT 1
    ) current ON NOT current.deleted
    WHERE entity.design_system_id = scope.owner
      AND (scope.tenant IS NULL OR entity.id = scope.tenant)
      AND (previous.tenant_id IS NULL OR previous.deleted)
)
SELECT entity.id FROM changed
JOIN LATERAL (
    SELECT * FROM token_values value WHERE value.id=changed.token_value_id OFFSET 0
) entity ON true
CROSS JOIN scope
LEFT JOIN new_tenants parent ON parent.id = entity.tenant_id
LEFT JOIN LATERAL (
    SELECT token_value_id, deleted FROM token_value_revisions revision
    WHERE revision.token_value_id = entity.id AND revision.version_sequence_number <= scope.previous_seq
    ORDER BY revision.version_sequence_number DESC LIMIT 1
) previous ON true
LEFT JOIN LATERAL (
    SELECT token_value_id, palette_id, value, overridden, detached, deleted FROM token_value_revisions revision
    WHERE revision.token_value_id = entity.id AND revision.version_sequence_number <= scope.current_seq
    ORDER BY revision.version_sequence_number DESC LIMIT 1
) current ON true
LEFT JOIN token_value_creation_baselines baseline ON baseline.token_value_id = entity.id
    AND baseline.design_system_version_id = scope.boundary AND baseline.design_system_id = scope.owner
WHERE entity.design_system_id = scope.owner
  AND (scope.tenant IS NULL OR entity.tenant_id = scope.tenant)
  AND (scope.after_id IS NULL OR entity.id > scope.after_id)
  AND (scope.token_type IS NULL OR CAST((SELECT type FROM token_revisions revision
      WHERE revision.token_id=entity.token_id AND revision.version_sequence_number<=scope.current_seq
      ORDER BY revision.version_sequence_number DESC LIMIT 1) AS text) IS NOT DISTINCT FROM scope.token_type)
  AND NOT (
      parent.id IS NOT NULL AND (previous.token_value_id IS NULL OR previous.deleted)
      AND current.token_value_id IS NOT NULL AND NOT current.deleted
      AND baseline.token_value_id IS NOT NULL
      AND current.palette_id IS NOT DISTINCT FROM baseline.palette_id
      AND COALESCE(current.value, 'null'::jsonb)::text IS NOT DISTINCT FROM COALESCE(baseline.value, 'null'::jsonb)::text
      AND current.overridden IS NOT DISTINCT FROM baseline.overridden
      AND current.detached IS NOT DISTINCT FROM baseline.detached
  )
ORDER BY changed.token_value_id LIMIT (SELECT page_limit FROM scope)
