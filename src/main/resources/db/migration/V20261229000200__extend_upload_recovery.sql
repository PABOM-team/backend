ALTER TABLE pending_uploads ADD COLUMN final_check BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_files_physical_storage_key ON files(physical_storage_key);
