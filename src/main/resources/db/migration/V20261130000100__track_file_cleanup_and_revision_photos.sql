ALTER TABLE files ADD COLUMN cleanup_retry_at DATETIME(6) NULL;
CREATE INDEX idx_files_cleanup_retry ON files (cleanup_retry_at, id);

ALTER TABLE care_record_revisions ADD COLUMN before_photo_file_id BIGINT NULL;
ALTER TABLE care_record_revisions ADD COLUMN after_photo_file_id BIGINT NULL;
ALTER TABLE care_record_revisions ADD COLUMN photo_refs_unknown BOOLEAN NOT NULL DEFAULT TRUE;
CREATE INDEX idx_record_revisions_before_photo ON care_record_revisions (before_photo_file_id);
CREATE INDEX idx_record_revisions_after_photo ON care_record_revisions (after_photo_file_id);
CREATE INDEX idx_record_revisions_photo_unknown ON care_record_revisions (photo_refs_unknown);
