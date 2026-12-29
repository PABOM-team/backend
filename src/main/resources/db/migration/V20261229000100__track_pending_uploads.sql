CREATE TABLE pending_uploads
(
    storage_key VARCHAR(500) NOT NULL PRIMARY KEY,
    created_at DATETIME(6) NOT NULL,
    due_at DATETIME(6) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    recheck BOOLEAN NOT NULL DEFAULT FALSE,
    INDEX idx_pending_uploads_due (due_at, storage_key)
);
