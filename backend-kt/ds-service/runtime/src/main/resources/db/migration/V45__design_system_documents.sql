-- Один версионируемый исходник design.md на ДС. Прежние системы не заполняются автоматически.
CREATE TABLE design_system_documents (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    design_system_id uuid NOT NULL REFERENCES design_systems(id) ON DELETE CASCADE,
    name text NOT NULL DEFAULT 'design.md' CHECK (name = 'design.md'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (design_system_id),
    UNIQUE (id, design_system_id)
);

CREATE TABLE design_system_document_revisions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    document_id uuid NOT NULL,
    design_system_id uuid NOT NULL,
    design_system_version_id uuid NOT NULL,
    version_sequence_number bigint NOT NULL,
    content text NOT NULL CHECK (octet_length(content) <= 262144),
    deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    FOREIGN KEY (document_id, design_system_id)
        REFERENCES design_system_documents(id, design_system_id) ON DELETE CASCADE,
    FOREIGN KEY (design_system_version_id, version_sequence_number, design_system_id)
        REFERENCES design_system_versions(id, sequence_number, design_system_id) ON DELETE CASCADE,
    UNIQUE (document_id, design_system_version_id)
);
CREATE INDEX design_document_revision_lookup
    ON design_system_document_revisions(document_id, version_sequence_number DESC);
CREATE INDEX design_document_revision_boundary
    ON design_system_document_revisions(design_system_id, design_system_version_id);

-- Те же механизмы редакций, уплотнения, публикации и уведомлений, что у остальных сущностей.
-- Условия окна наполнения исключают построчную обработку исходного шаблона.
CREATE TRIGGER document_touch_draft BEFORE INSERT OR UPDATE OR DELETE ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') = '')
    EXECUTE FUNCTION touch_design_system_draft_revision();
CREATE TRIGGER document_edit_state AFTER INSERT ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') = '')
    EXECUTE FUNCTION track_subject_edit_revision('design-document', 'document_id');
CREATE TRIGGER document_zz_compact AFTER INSERT ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') = '')
    EXECUTE FUNCTION compact_subject_draft_revision('design-document', 'design_system_documents', 'document_id');
CREATE CONSTRAINT TRIGGER document_bump_draft AFTER INSERT OR DELETE ON design_system_document_revisions
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
    WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') = '')
    EXECUTE FUNCTION bump_design_system_draft_revision();
CREATE TRIGGER document_collect_invalidation_scope AFTER INSERT OR DELETE ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') = '')
    EXECUTE FUNCTION collect_draft_invalidation_scope('documentation');

CREATE TRIGGER document_seed_guard_insert BEFORE INSERT ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') <> '' AND (
        NEW.design_system_id::text IS DISTINCT FROM current_setting('ds.baseline_seed', true)
        OR NEW.version_sequence_number <> 0))
    EXECUTE FUNCTION reject_baseline_seed_foreign_write();
CREATE TRIGGER document_seed_guard_change BEFORE UPDATE OR DELETE ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') <> '')
    EXECUTE FUNCTION reject_baseline_seed_foreign_write();

-- Откат и уплотнение удаляют строку черновика: токен документа должен продвигаться и при DELETE.
CREATE TRIGGER document_edit_state_delete AFTER DELETE ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') = '')
    EXECUTE FUNCTION track_subject_edit_revision('design-document', 'document_id');
