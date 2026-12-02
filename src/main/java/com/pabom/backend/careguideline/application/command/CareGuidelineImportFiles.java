package com.pabom.backend.careguideline.application.command;

import org.springframework.web.multipart.MultipartFile;

public record CareGuidelineImportFiles(
        MultipartFile stages,
        MultipartFile items,
        MultipartFile standards,
        MultipartFile stageThresholds,
        MultipartFile descriptions,
        MultipartFile environments
) {
    public CareGuidelineImportFiles(MultipartFile stages, MultipartFile items, MultipartFile standards,
            MultipartFile stageThresholds, MultipartFile descriptions) {
        this(stages, items, standards, stageThresholds, descriptions, null);
    }
}
