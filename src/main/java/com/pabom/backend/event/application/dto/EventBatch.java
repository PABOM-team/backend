package com.pabom.backend.event.application.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.pabom.backend.event.domain.type.EventPlatform;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record EventBatch(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "550e8400-e29b-41d4-a716-446655440001")
        UUID deviceId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "550e8400-e29b-41d4-a716-446655440002")
        UUID sessionId,
        @Schema(maxLength = 100, example = "1.0.0", description = "숫자로 시작하는 버전 코드")
        String appVersion,
        @Schema(nullable = true, example = "IOS") EventPlatform platform,
        @ArraySchema(minItems = 1, maxItems = 50,
                arraySchema = @Schema(requiredMode = Schema.RequiredMode.REQUIRED))
        List<Item> events
) {
    public EventBatch(UUID deviceId, UUID sessionId, String appVersion, List<Item> events) {
        this(deviceId, sessionId, appVersion, null, events);
    }

    public record Item(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "550e8400-e29b-41d4-a716-446655440003")
            UUID eventId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 100, example = "pet_registration_started") String name,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-11-29T17:30:00+09:00")
            OffsetDateTime occurredAt,
            @Schema(example = "SCR-H01", maxLength = 100, description = "SCR-* 화면 코드") String screenId,
            @Schema(type = "object", example = "{\"entry\":\"PETS_LIST\"}") JsonNode props
    ) {
    }
}
