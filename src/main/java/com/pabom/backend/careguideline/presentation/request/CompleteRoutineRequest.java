package com.pabom.backend.careguideline.presentation.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.deser.std.JsonNodeDeserializer;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.pabom.backend.global.web.UxDuration;
import com.pabom.backend.record.domain.type.FeedingOutcome;
import com.pabom.backend.record.domain.type.TimePrecision;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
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
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @Schema(implementation = Integer.class, nullable = true, minimum = "0", maximum = "600000", example = "7000",
                description = "기록 시작부터 저장 버튼을 누를 때까지의 밀리초. 값이 유효하지 않으면 저장만 진행합니다.")
        @JsonDeserialize(using = OptionalDurationNode.class) JsonNode uxDurationMs,
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @Schema(implementation = Integer.class, nullable = true, deprecated = true, minimum = "0", maximum = "600000",
                description = "레거시 필드. uxDurationMs를 명시하면 null이나 잘못된 값이어도 신규 필드를 우선합니다.")
        JsonNode durationMs
) {
    public CompleteRoutineRequest(UUID clientRequestId, OffsetDateTime occurredAt, TimePrecision timePrecision,
                                  FeedingOutcome outcome, BigDecimal valueNum, JsonNode detail, String memo) {
        this(clientRequestId, occurredAt, timePrecision, outcome, valueNum, detail, memo, null);
    }

    public CompleteRoutineRequest(UUID clientRequestId, OffsetDateTime occurredAt, TimePrecision timePrecision,
                                  FeedingOutcome outcome, BigDecimal valueNum, JsonNode detail, String memo,
                                  Long durationMs) {
        this(clientRequestId, occurredAt, timePrecision, outcome, valueNum, detail, memo,
                null, durationMs == null ? null : LongNode.valueOf(durationMs));
    }

    public static final class OptionalDurationNode extends JsonNodeDeserializer {
        @Override
        public Object getAbsentValue(DeserializationContext context) {
            return null;
        }

        @Override
        public JsonNode getNullValue(DeserializationContext context) {
            return NullNode.getInstance();
        }
    }

    public Integer eventDurationMs() {
        // 명시적인 null도 신규 필드의 값으로 취급해 JSON 필드 순서에 따라 결과가 바뀌지 않게 한다.
        return UxDuration.normalize(uxDurationMs != null ? uxDurationMs : durationMs);
    }
}
