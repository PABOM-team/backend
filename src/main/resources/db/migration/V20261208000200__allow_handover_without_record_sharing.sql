ALTER TABLE handover_cards
    ADD CONSTRAINT chk_handover_record_days_allowed CHECK (record_days IN (0, 14, 28));

ALTER TABLE handover_cards
    DROP CONSTRAINT chk_handover_record_days;
