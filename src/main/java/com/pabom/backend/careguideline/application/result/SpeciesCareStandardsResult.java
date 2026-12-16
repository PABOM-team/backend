package com.pabom.backend.careguideline.application.result;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

public record SpeciesCareStandardsResult(
        String guidelineVersion,
        Long speciesId,
        String speciesCode,
        String speciesName,
        List<LifeStageStandards> lifeStages,
        @Schema(description = "적용 버전의 안내용 환경 기준. 데이터가 없으면 빈 배열")
        List<EnvironmentStandard> environments
) {
    public record EnvironmentStandard(
            String environmentCode,
            String displayName,
            @Schema(description = "수치 범위를 적용하지 않는 행에서는 null", nullable = true) BigDecimal minValue,
            @Schema(description = "수치 범위를 적용하지 않는 행에서는 null", nullable = true) BigDecimal maxValue,
            @Schema(example = "C", nullable = true) String unit,
            String description,
            @Schema(description = "기존 분류로 대응할 수 없는 경우 null", nullable = true) String evidenceLevel,
            String evidenceSourceLabel,
            String sourceRefs
    ) {}

    public record LifeStageStandards(
            String lifeStage,
            String appliedLifeStage,
            List<CareItemStandard> careItems
    ) {}

    public record CareItemStandard(
            String careItemCode,
            String careItemName,
            int defaultCycleDays,
            int minDays,
            int maxDays,
            boolean defaultEnabled,
            String recordType,
            String feedResultSet,
            String defaultFoodName,
            String evidenceLevel,
            String sourceRefs,
            String description
    ) {}
}

