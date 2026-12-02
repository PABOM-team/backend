package com.pabom.backend.event.presentation;

import static com.pabom.backend.event.presentation.EventOpenApiExamples.*;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.event.application.dto.EventBatch;
import com.pabom.backend.event.application.dto.EventBatchResult;
import com.pabom.backend.event.application.service.EventCollectionService;
import com.pabom.backend.event.domain.error.EventErrorCode;
import com.pabom.backend.event.domain.policy.EventValidationPolicy;
import com.pabom.backend.event.domain.type.EventPlatform;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.global.security.JwtAuthenticationFilter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "이벤트 수집")
public class EventController {

    private static final Pattern APP_VERSION =
            Pattern.compile("[0-9]+(?:\\.[0-9]+)*(?:[-+][A-Za-z0-9]+(?:[.\\-][A-Za-z0-9]+)*)?");

    private final EventCollectionService service;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final int maxBodyBytes;

    public EventController(EventCollectionService service, ObjectMapper mapper, Clock clock,
                           @Value("${app.events.max-body-bytes:65536}") int maxBodyBytes) {
        if (maxBodyBytes < 1 || maxBodyBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("이벤트 요청 크기 설정이 올바르지 않습니다.");
        }
        this.service = service;
        this.mapper = mapper;
        this.clock = clock;
        this.maxBodyBytes = maxBodyBytes;
    }

    @Operation(summary = "클라이언트 사용 이벤트 묶음 전송", description = DESCRIPTION,
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION),
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = EventBatch.class),
                            examples = @ExampleObject(value = REQUEST))))
    @ApiResponse(responseCode = "202", description = "이벤트 묶음 처리 완료",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, examples = {
                    @ExampleObject(name = "전체 성공", value = SUCCESS),
                    @ExampleObject(name = "중복 포함", value = DUPLICATED),
                    @ExampleObject(name = "부분 성공", value = PARTIAL),
                    @ExampleObject(name = "전체 거절", value = REJECTED)
            }))
    @ApiResponse(responseCode = "400", description = "요청 구조 검증 실패",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, examples = @ExampleObject(value = INVALID)))
    @ApiResponse(responseCode = "401", description = "인증 실패",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, examples = {
                    @ExampleObject(name = "AUTH_REQUIRED", value = AUTH_REQUIRED),
                    @ExampleObject(name = "TOKEN_INVALID", value = TOKEN_INVALID),
                    @ExampleObject(name = "TOKEN_EXPIRED", value = TOKEN_EXPIRED),
                    @ExampleObject(name = "USER_WITHDRAWN", value = USER_WITHDRAWN)
            }))
    @ApiResponse(responseCode = "413", description = "이벤트 수 또는 본문 크기 초과",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, examples = @ExampleObject(value = TOO_LARGE)))
    @ApiResponse(responseCode = "429", description = "요청 횟수 제한 초과",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, examples = @ExampleObject(value = RATE_LIMIT)))
    @PostMapping(path = "/api/v1/events", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponseBody<EventBatchResult>> collect(
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        if (user == null) {
            Object error = request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE);
            throw new BusinessException(error instanceof BaseErrorCode code ? code : AuthErrorCode.AUTH_REQUIRED);
        }
        Instant receivedAt = clock.instant();
        EventBatch batch = readBatch(request);
        return ResponseEntity.accepted().body(ApiResponseBody.success(
                service.collect(batch, user.userId(), receivedAt), request));
    }

    private EventBatch readBatch(HttpServletRequest request) {
        if (request.getContentLengthLong() > maxBodyBytes) {
            throw new BusinessException(EventErrorCode.EVENT_BATCH_TOO_LARGE);
        }
        JsonNode body;
        try {
            // Content-Length가 없어도 상한보다 한 바이트까지만 읽어 실제 전송 크기를 확인한다.
            byte[] bytes = request.getInputStream().readNBytes(maxBodyBytes + 1);
            if (bytes.length > maxBodyBytes) {
                throw new BusinessException(EventErrorCode.EVENT_BATCH_TOO_LARGE);
            }
            body = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(bytes);
        } catch (IOException exception) {
            throw invalid();
        }
        if (body == null || !body.isObject()) {
            throw invalid();
        }
        JsonNode events = body.path("events");
        if (!events.isArray() || events.isEmpty()) {
            throw invalid();
        }
        if (events.size() > 50) {
            throw new BusinessException(EventErrorCode.EVENT_BATCH_TOO_LARGE);
        }

        UUID deviceId = uuid(body, "deviceId");
        UUID sessionId = uuid(body, "sessionId");
        String appVersion = text(body, "appVersion", false);
        // 버전 필드에도 메모, URL 또는 토큰 같은 자유 입력이 저장되지 않게 한다.
        if (appVersion != null && !APP_VERSION.matcher(appVersion).matches()) {
            throw invalid();
        }
        var items = new ArrayList<EventBatch.Item>(events.size());
        for (JsonNode event : events) {
            String screenId = text(event, "screenId", false);
            if (screenId != null && !EventValidationPolicy.isScreen(screenId)) {
                throw invalid();
            }
            items.add(new EventBatch.Item(uuid(event, "eventId"), text(event, "name", true),
                    date(event), screenId, event.get("props")));
        }
        return new EventBatch(deviceId, sessionId, appVersion, platform(body), items);
    }

    private EventPlatform platform(JsonNode body) {
        String value = text(body, "platform", false);
        if (value == null) {
            return null;
        }
        try {
            return EventPlatform.valueOf(value);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private UUID uuid(JsonNode node, String field) {
        String value = text(node, field, true);
        try {
            UUID uuid = UUID.fromString(value);
            if (uuid.toString().equalsIgnoreCase(value)) {
                return uuid;
            }
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
        throw invalid();
    }

    private OffsetDateTime date(JsonNode node) {
        try {
            return OffsetDateTime.parse(text(node, "occurredAt", true));
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
    }

    private String text(JsonNode node, String field, boolean required) {
        JsonNode value = node.path(field);
        if (!required && (value.isMissingNode() || value.isNull())) {
            return null;
        }
        if (!value.isTextual() || value.textValue().length() > 100 || required && value.textValue().isBlank()) {
            throw invalid();
        }
        return value.textValue();
    }

    private BusinessException invalid() {
        return new BusinessException(AuthErrorCode.VALIDATION_FAILED);
    }
}
