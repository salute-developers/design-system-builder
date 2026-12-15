-- A retry must know the original S3 key even if the process died after PutObject.
CREATE TABLE documentation_upload_reservations (
    project_id VARCHAR(80) NOT NULL,
    sha256 VARCHAR(64) NOT NULL,
    bundle_id VARCHAR(80) NOT NULL,
    job_id VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (project_id, sha256)
);
