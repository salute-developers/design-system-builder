-- Откат и уплотнение удаляют строку черновика: токен документа должен продвигаться и при DELETE.
CREATE TRIGGER document_edit_state_delete AFTER DELETE ON design_system_document_revisions
    FOR EACH ROW WHEN (COALESCE(current_setting('ds.baseline_seed', true), '') = '')
    EXECUTE FUNCTION track_subject_edit_revision('design-document', 'document_id');
