CREATE TABLE shared_photo_objects (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    storage_key VARCHAR(500) NOT NULL,
    CONSTRAINT uk_shared_photo_objects_storage_key UNIQUE (storage_key)
);

ALTER TABLE files ADD COLUMN shared_object_id BIGINT NULL;
ALTER TABLE files ADD COLUMN physical_storage_key VARCHAR(500) NULL;
ALTER TABLE files ADD COLUMN album_pet_id BIGINT NULL;
ALTER TABLE files ADD COLUMN album_date DATETIME(6) NULL;
CREATE INDEX idx_files_shared_object ON files(shared_object_id);
CREATE INDEX idx_files_album_pet_date ON files(album_pet_id, album_date, id);
ALTER TABLE files ADD CONSTRAINT fk_files_shared_object
    FOREIGN KEY (shared_object_id) REFERENCES shared_photo_objects(id);
ALTER TABLE files ADD CONSTRAINT fk_files_album_pet
    FOREIGN KEY (album_pet_id) REFERENCES pets(id) ON DELETE SET NULL;

ALTER TABLE pets ADD COLUMN registration_source VARCHAR(20) NULL;

CREATE TABLE handover_cards (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(12) NOT NULL,
    code_hash VARCHAR(64) NOT NULL,
    sender_id BIGINT NOT NULL,
    pet_id BIGINT NOT NULL,
    active_pet_id BIGINT NULL,
    request_id VARCHAR(36) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    pet_name VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    handover_date DATE NOT NULL,
    share_routines BOOLEAN NOT NULL,
    record_days INT NOT NULL,
    share_nickname BOOLEAN NOT NULL,
    photo_count INT NOT NULL,
    has_photo BOOLEAN NOT NULL,
    routine_count INT NOT NULL,
    history_count INT NOT NULL,
    snapshot LONGTEXT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    last_viewed_at DATETIME(6) NULL,
    view_count BIGINT NOT NULL DEFAULT 0,
    accepted_at DATETIME(6) NULL,
    revoked_at DATETIME(6) NULL,
    CONSTRAINT uk_handover_code UNIQUE (code_hash),
    CONSTRAINT uk_handover_sender_request UNIQUE (sender_id, request_id),
    CONSTRAINT uk_handover_active_pet UNIQUE (active_pet_id),
    CONSTRAINT fk_handover_active_pet FOREIGN KEY (active_pet_id) REFERENCES pets(id),
    CONSTRAINT fk_handover_sender FOREIGN KEY (sender_id) REFERENCES users(id),
    CONSTRAINT chk_handover_record_days CHECK (record_days IN (14, 28)),
    CONSTRAINT chk_handover_photo_count CHECK (photo_count BETWEEN 0 AND 10),
    CONSTRAINT chk_handover_status CHECK (
        (status = 'ACTIVE' AND snapshot IS NOT NULL AND active_pet_id IS NOT NULL AND active_pet_id = pet_id)
        OR (status IN ('ACCEPTED', 'EXPIRED', 'REVOKED') AND snapshot IS NULL AND active_pet_id IS NULL)
    )
);
CREATE INDEX idx_handover_status_expiry ON handover_cards(status, expires_at, id);
CREATE INDEX idx_handover_sender_created ON handover_cards(sender_id, created_at, id);

CREATE TABLE handover_photo_references (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    card_id BIGINT NOT NULL,
    file_id BIGINT NOT NULL,
    CONSTRAINT fk_handover_photo_card FOREIGN KEY (card_id) REFERENCES handover_cards(id) ON DELETE CASCADE,
    CONSTRAINT fk_handover_photo_file FOREIGN KEY (file_id) REFERENCES files(id),
    CONSTRAINT uk_handover_photo_card_file UNIQUE (card_id, file_id),
    INDEX idx_handover_photo_file (file_id)
);

CREATE TABLE handover_receipts (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    receiver_id BIGINT NOT NULL,
    request_id VARCHAR(36) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    code_hash VARCHAR(64) NOT NULL,
    pet_id BIGINT NOT NULL,
    response LONGTEXT NOT NULL,
    CONSTRAINT uk_handover_receiver_request UNIQUE (receiver_id, request_id),
    CONSTRAINT uk_handover_receipt_code UNIQUE (code_hash),
    CONSTRAINT fk_handover_receiver FOREIGN KEY (receiver_id) REFERENCES users(id),
    CONSTRAINT fk_handover_receipt_pet FOREIGN KEY (pet_id) REFERENCES pets(id) ON DELETE CASCADE
);

CREATE INDEX idx_care_records_handover_window ON care_records(user_id, pet_id, deleted_at, occurred_at, id);
