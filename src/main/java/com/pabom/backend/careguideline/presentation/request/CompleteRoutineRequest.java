package com.pabom.backend.careguideline.presentation.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.pabom.backend.global.web.StrictLongDeserializer;
import com.pabom.backend.record.domain.type.FeedingOutcome;
import com.pabom.backend.record.domain.type.TimePrecision;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record CompleteRoutineRequest(
        @NotNull UUID clientRequestId,
        @Schema(nullable = true) OffsetDateTime occurredAt,
        @Schema(nullable = true, defaultValue = "EXACT") TimePrecision timePrecision,
        @Schema(nullable = true, description = "크레스티드 게코 DIET: EATING_TRACE_FOUND, EATING_TRACE_NOT_FOUND, NOT_OBSERVED. 그 외 급여: ATE_ALL, ATE_PART, REFUSED, NOT_OBSERVED", allowableValues = {"ATE_ALL", "ATE_PART", "REFUSED", "NOT_OBSERVED", "EATING_TRACE_FOUND", "EATING_TRACE_NOT_FOUND"}) FeedingOutcome outcome,
        @Schema(nullable = true) BigDecimal valueNum,
        @Schema(nullable = true) JsonNode detail,
        @Size(max = 500) @Schema(nullable = true) String memo,
        // 사용자 조작 시간은 FE에서만 측정할 수 있으며, 기존 클라이언트는 생략할 수 있다.
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @JsonDeserialize(using = StrictLongDeserializer.class)
        @PositiveOrZero
        @Schema(nullable = true, minimum = "0", example = "7000", requiredMode = Schema.RequiredMode.NOT_REQUIRED,
                description = "사용자가 기록을 시작한 시점부터 저장 버튼을 클릭하기까지의 소요 시간(ms). 프론트엔드에서 측정하여 전달하는 선택 값.")
        Long durationMs
) {
    public CompleteRoutineRequest(UUID clientRequestId, OffsetDateTime occurredAt, TimePrecision timePrecision,
                                  FeedingOutcome outcome, BigDecimal valueNum, JsonNode detail, String memo) {
        this(clientRequestId, occurredAt, timePrecision, outcome, valueNum, detail, memo, null);
    }
}
