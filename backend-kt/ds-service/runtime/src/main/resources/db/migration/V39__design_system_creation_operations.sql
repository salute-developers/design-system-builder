CREATE TABLE design_system_creation_operations (
    id uuid PRIMARY KEY,
    project_id text NOT NULL,
    actor_id text NOT NULL,
    is_admin boolean NOT NULL,
    request_key text NOT NULL,
    request_hash text NOT NULL,
    name text NOT NULL,
    project_name text NOT NULL,
    description text,
    channel text NOT NULL,
    cursor_id uuid,
    state text NOT NULL DEFAULT 'pending',
    owner uuid,
    lease_until timestamptz,
    queued_at timestamptz NOT NULL DEFAULT now(),
    status integer,
    body text,
    UNIQUE (project_id, request_key)
);
CREATE INDEX design_system_creation_pending ON design_system_creation_operations (queued_at, id)
    WHERE status IS NULL;
