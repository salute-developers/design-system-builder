WITH grouped AS (
    SELECT journal_action_key AS key, changed_at FROM journal_actions actions
    WHERE design_system_version_id=?
      @groupPosition@
      AND EXISTS (
          SELECT 1 FROM entity_edit_states edits @join@
          WHERE edits.design_system_version_id=actions.design_system_version_id
            AND edits.journal_action_id=actions.action_id AND @predicate@
      )
    ORDER BY changed_at DESC, journal_action_key DESC LIMIT @limit@
), singles AS (
    SELECT journal_subject_key AS key, updated_at AS changed_at FROM entity_edit_states edits @join@
    WHERE edits.design_system_version_id=? AND journal_action_id IS NULL AND revision>0
      @singlePosition@ AND @predicate@
    ORDER BY updated_at DESC, journal_subject_key DESC LIMIT @limit@
)
SELECT key, changed_at FROM (
    SELECT * FROM grouped UNION ALL SELECT * FROM singles
) candidates ORDER BY changed_at DESC, key DESC LIMIT @limit@
