ALTER TABLE core_releases ADD COLUMN pull_request_number integer;
ALTER TABLE core_releases ADD CONSTRAINT core_release_pull_request_check
    CHECK (pull_request_number IS NULL OR (pull_request_number > 0 AND platform = 'compose' AND channel = 'dev'));

ALTER TABLE compose_preview_plugin_builds ADD COLUMN pull_request_number integer;
ALTER TABLE compose_preview_plugin_builds ADD CONSTRAINT preview_plugin_pull_request_check
    CHECK (pull_request_number IS NULL OR (pull_request_number > 0 AND platform = 'compose' AND NOT active));

ALTER TABLE states ADD COLUMN preview_only boolean NOT NULL DEFAULT false;
ALTER TABLE states ADD CONSTRAINT states_preview_only_is_common CHECK (NOT preview_only OR component_id IS NULL);
ALTER TABLE core_release_states ALTER COLUMN component_id DROP NOT NULL;
