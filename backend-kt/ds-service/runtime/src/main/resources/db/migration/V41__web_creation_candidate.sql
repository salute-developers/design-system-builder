ALTER TABLE design_system_creation_operations
    ADD COLUMN web_channel text CHECK (web_channel IN ('dev', 'stable')),
    ADD COLUMN web_candidate_id uuid,
    ADD COLUMN web_cursor_id uuid;
