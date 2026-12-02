package com.pabom.backend.careguideline.presentation.response;

import com.pabom.backend.careguideline.domain.type.CareGuidelineImportMode;
import io.swagger.v3.oas.annotations.media.Schema;

public record CareEnvironmentImportResponse(
        @Schema(example = "1.2") String versionLabel,
        CareGuidelineImportMode mode,
        boolean valid,
        boolean persisted,
        @Schema(example = "17") int environmentsCount
) {}
