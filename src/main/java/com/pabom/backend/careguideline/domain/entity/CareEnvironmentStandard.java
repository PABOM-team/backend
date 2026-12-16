package com.pabom.backend.careguideline.domain.entity;

import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.Getter;

@Entity
@Getter
@Table(name = "care_environment_standards", uniqueConstraints = @UniqueConstraint(
        name = "uk_care_environment_version_species_code",
        columnNames = {"guideline_version_id", "species_id", "environment_code"}))
public class CareEnvironmentStandard {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "guideline_version_id", nullable = false) private Long guidelineVersionId;
    @Column(name = "species_id", nullable = false) private Long speciesId;
    @Column(name = "environment_code", nullable = false, length = 50) private String environmentCode;
    @Column(name = "display_name", nullable = false, length = 100) private String displayName;
    @Column(name = "min_value", precision = 19, scale = 4) private BigDecimal minValue;
    @Column(name = "max_value", precision = 19, scale = 4) private BigDecimal maxValue;
    @Column(length = 10) private String unit;
    @Column(nullable = false, columnDefinition = "TEXT") private String description;
    @Column(name = "evidence_level", length = 30) private String evidenceLevel;
    @Column(name = "evidence_source_label", nullable = false, length = 100) private String evidenceSourceLabel;
    @Column(name = "source_refs", nullable = false, columnDefinition = "TEXT") private String sourceRefs;

    protected CareEnvironmentStandard() {}

    public static CareEnvironmentStandard of(Long versionId, Long speciesId, String code, String displayName,
            BigDecimal min, BigDecimal max, String unit, String description, String evidenceLevel,
            String sourceLabel, String sourceRefs) {
        CareEnvironmentStandard standard = new CareEnvironmentStandard();
        standard.guidelineVersionId = versionId;
        standard.speciesId = speciesId;
        standard.environmentCode = code;
        standard.displayName = displayName;
        standard.minValue = min;
        standard.maxValue = max;
        standard.unit = unit;
        standard.description = description;
        standard.evidenceLevel = evidenceLevel;
        standard.evidenceSourceLabel = sourceLabel;
        standard.sourceRefs = sourceRefs;
        return standard;
    }
}
