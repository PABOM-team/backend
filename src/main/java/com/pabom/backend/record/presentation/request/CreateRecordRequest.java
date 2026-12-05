package com.pabom.backend.record.presentation.request;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import com.pabom.backend.global.web.UxDuration;
import com.pabom.backend.record.domain.type.FeedingOutcome;
import com.pabom.backend.record.domain.type.TimePrecision;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

public record CreateRecordRequest(
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID clientRequestId,
        @NotNull @Positive @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long petId,
        @NotBlank @Size(max = 50) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "FEEDING") String itemCode,
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED, type = "string", format = "date-time") OffsetDateTime occurredAt,
        @Schema(nullable = true, allowableValues = {"EXACT", "DATE_ONLY"}, defaultValue = "EXACT") TimePrecision timePrecision,
        @Schema(nullable = true, description = "크레스티드 게코 DIET: EATING_TRACE_FOUND, EATING_TRACE_NOT_FOUND, NOT_OBSERVED. 그 외 급여: ATE_ALL, ATE_PART, REFUSED, NOT_OBSERVED", allowableValues = {"ATE_ALL", "ATE_PART", "REFUSED", "NOT_OBSERVED", "EATING_TRACE_FOUND", "EATING_TRACE_NOT_FOUND"}) FeedingOutcome outcome,
        @Schema(nullable = true) BigDecimal valueNum,
        @Schema(nullable = true, description = "SHED: stage(STARTED|FINISHED|NOT_SURE), observedDirectly(boolean)") JsonNode detail,
        @Size(max = 200) @Schema(nullable = true, maxLength = 200, description = "메모(최대 200자)") String memo,
        @Positive @Schema(nullable = true) Long photoFileId,
        @Schema(nullable = true, minimum = "0", maximum = "600000", example = "3500",
                description = "기록 시작부터 저장 버튼을 누를 때까지의 밀리초. 값이 유효하지 않으면 저장만 진행합니다.")
        Integer uxDurationMs,
        @JsonIgnore Integer eventDurationMs,
        @Null(message = "photoFileIds 대신 단일 photoFileId를 사용하세요.")
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        @Schema(hidden = true) JsonNode photoFileIds
) {
    public CreateRecordRequest(UUID clientRequestId, Long petId, String itemCode, OffsetDateTime occurredAt,
                               TimePrecision timePrecision, FeedingOutcome outcome, BigDecimal valueNum,
                               JsonNode detail, String memo, Long photoFileId, Integer uxDurationMs) {
        this(clientRequestId, petId, itemCode, occurredAt, timePrecision, outcome, valueNum, detail, memo,
                photoFileId, UxDuration.normalize(uxDurationMs), UxDuration.normalize(uxDurationMs), null);
    }

    @JsonCreator
    public static CreateRecordRequest fromJson(
            @JsonProperty("clientRequestId") UUID clientRequestId,
            @JsonProperty("petId") Long petId,
            @JsonProperty("itemCode") String itemCode,
            @JsonProperty("occurredAt") OffsetDateTime occurredAt,
            @JsonProperty("timePrecision") TimePrecision timePrecision,
            @JsonProperty("outcome") FeedingOutcome outcome,
            @JsonProperty("valueNum") BigDecimal valueNum,
            @JsonProperty("detail") JsonNode detail,
            @JsonProperty("memo") String memo,
            @JsonProperty("photoFileId") Long photoFileId,
            @JsonProperty("photoFileIds") JsonNode photoFileIds,
            @JsonProperty("uxDurationMs") @JsonDeserialize(using = DurationInputDeserializer.class) DurationInput duration
    ) {
        return new CreateRecordRequest(clientRequestId, petId, itemCode, occurredAt, timePrecision, outcome,
                valueNum, detail, memo, photoFileId, duration == null ? null : duration.legacyValue(),
                duration == null ? null : duration.eventValue(),
                photoFileIds == null || photoFileIds.isNull() ? null : photoFileIds);
    }

    public record DurationInput(Integer legacyValue, Integer eventValue) {}

    public static final class DurationInputDeserializer extends StdDeserializer<DurationInput> {
        public DurationInputDeserializer() {
            super(DurationInput.class);
        }

        @Override
        public DurationInput deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            JsonNode raw = parser.readValueAsTree();
            Integer legacyValue;
            try {
                // 과거 Jackson이 정수로 변환해 승인한 요청도 같은 해시로 재시도할 수 있게 한다.
                legacyValue = UxDuration.normalize(parser.getCodec().treeToValue(raw, Integer.class));
            } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
                legacyValue = null;
            }
            return new DurationInput(legacyValue, UxDuration.normalize(raw));
        }
    }
}
