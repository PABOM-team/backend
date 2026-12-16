CREATE TABLE care_environment_standards
(
    id                    BIGINT        NOT NULL AUTO_INCREMENT,
    guideline_version_id  BIGINT        NOT NULL,
    species_id            BIGINT        NOT NULL,
    environment_code      VARCHAR(50)   NOT NULL,
    display_name          VARCHAR(100)  NOT NULL,
    min_value             DECIMAL(19,4) NULL,
    max_value             DECIMAL(19,4) NULL,
    unit                  VARCHAR(10)   NULL,
    description           TEXT          NOT NULL,
    evidence_level        VARCHAR(30)   NULL,
    evidence_source_label VARCHAR(100)  NOT NULL,
    source_refs           TEXT          NOT NULL,
    CONSTRAINT pk_care_environment_standards PRIMARY KEY (id),
    CONSTRAINT uk_care_environment_version_species_code UNIQUE (guideline_version_id, species_id, environment_code),
    CONSTRAINT fk_care_environment_version FOREIGN KEY (guideline_version_id)
        REFERENCES care_guideline_versions (id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_care_environment_species FOREIGN KEY (species_id)
        REFERENCES species (id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    INDEX idx_care_environment_species (species_id)
);
