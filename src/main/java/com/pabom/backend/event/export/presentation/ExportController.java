package com.pabom.backend.event.export.presentation;

import static com.pabom.backend.event.export.presentation.ExportOpenApiExamples.*;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.config.OpenApiSchemas;
import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.event.export.application.ExportQuery;
import com.pabom.backend.event.export.application.ExportService;
import com.pabom.backend.event.export.application.ExportUserKey;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Slf4j
@Tag(name = "운영 데이터 내보내기")
public class ExportController {

    private final ExportService service;
    private final ExportUserKey keys;

    @Operation(summary = "운영 데이터 CSV 다운로드", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION),
            description = """
                    ADMIN 전용입니다. KST 기준 조회일을 양 끝 포함 최대 62일까지 지정합니다.
                    결과가 없으면 UTF-8 BOM과 CSV 헤더를 반환합니다.
                    events는 기간 내 과거 이벤트도 내보냅니다. 신규 수집 대상은 EV-04, EV-08, EV-10, EV-12입니다.
                    기본 계정 유형은 GENERAL·EVAL입니다. TEAM·DEMO·TESTER_NONKEEPER는 includeExcluded=true가 필요합니다.
                    cohort와 accountType은 AND 조건입니다. 분류할 수 없는 과거 익명 이벤트는 필터 없는 events에만 포함합니다.
                    metrics는 기간 내 연결된 이벤트가 있는 사용자 및 활동이 없는 EVAL의 행도 반환합니다.
                    M-01은 조회 기간 내 사용자 최초 CLIENT EV-04부터 유효한 due_count > 0의 첫 CLIENT EV-08까지를 계산합니다.
                    기간 시작 전 EV-04가 있거나 측정 완료 전 EV-04가 반복되면 M-01은 빈 값입니다.
                    최초 측정 완료 이후의 이벤트는 M-01에 영향을 주지 않습니다.
                    M-02는 SERVER EV-10·EV-12의 유효한 duration_ms를 사용합니다.
                    M-03은 EVAL의 SERVER EV-10·EV-12 발생일을 from부터 7일 단위로 처음 두 주에서 집계합니다.
                    조회 범위에 포함되고 KST 기준 종료된 주차만 표시합니다. 두 주 모두 각 3일 이상이면 달성입니다.
                    """)
    @ApiResponse(responseCode = "200", description = "CSV 다운로드",
            headers = {
                    @Header(name = HttpHeaders.CONTENT_DISPOSITION,
                            schema = @Schema(type = "string", example = "attachment; filename=pabom_events_2026-11-01_2026-11-29.csv")),
                    @Header(name = HttpHeaders.CONTENT_LENGTH, description = "생성된 CSV의 전체 바이트 수",
                            schema = @Schema(type = "integer", format = "int64"))
            },
            content = @Content(mediaType = "text/csv; charset=UTF-8", schema = @Schema(type = "string"),
                    examples = {@ExampleObject(name = "events", value = EVENTS), @ExampleObject(name = "metrics", value = METRICS)}))
    @ApiResponse(responseCode = "400", description = "유형 또는 요청 형식 오류",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                    examples = {@ExampleObject(name = "EXPORT_TYPE_INVALID", value = INVALID_TYPE),
                            @ExampleObject(name = "VALIDATION_FAILED", value = INVALID)}))
    @ApiResponse(responseCode = "401", description = "인증 필요",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                    examples = @ExampleObject(value = AUTH_REQUIRED)))
    @ApiResponse(responseCode = "403", description = "관리자 권한 필요",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                    examples = @ExampleObject(value = FORBIDDEN)))
    @ApiResponse(responseCode = "422", description = "기간 역전 또는 최대 조회 기간 초과",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                    examples = @ExampleObject(value = INVALID_RANGE)))
    @ApiResponse(responseCode = "500", description = "내보내기 설정 또는 서버 오류",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                    examples = @ExampleObject(value = INTERNAL)))
    @GetMapping("/api/v1/admin/exports/{type}")
    public void download(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUser user,
            @Parameter(description = "다운로드 유형", schema = @Schema(allowableValues = {"events", "metrics"}), example = "events")
            @PathVariable String type,
            @Parameter(description = "조회 시작일", required = true, schema = @Schema(type = "string", format = "date"), example = "2026-11-01")
            @RequestParam(required = false) String from,
            @Parameter(description = "조회 종료일", required = true, schema = @Schema(type = "string", format = "date"), example = "2026-11-29")
            @RequestParam(required = false) String to,
            @Parameter(description = "현재 users.test_cohort 값", example = "UT1")
            @RequestParam(required = false) String cohort,
            @Parameter(description = "제외 계정(TEAM·DEMO·TESTER_NONKEEPER) 포함 여부", schema = @Schema(type = "boolean", defaultValue = "false"))
            @RequestParam(required = false) String includeExcluded,
            @Parameter(description = "현재 계정 유형. 기본 제외 유형은 includeExcluded=true 필요",
                    schema = @Schema(implementation = com.pabom.backend.user.domain.type.AccountType.class), example = "EVAL")
            @RequestParam(required = false) String accountType,
            HttpServletResponse response) throws IOException {
        // CSV를 요청한 클라이언트에도 검증 실패는 공통 JSON 응답으로 보낸다.
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (user == null) {
            throw new BusinessException(AuthErrorCode.AUTH_REQUIRED);
        }
        service.requireAdmin(user.userId());
        ExportQuery query = ExportQuery.parse(type, from, to, cohort, includeExcluded, accountType);
        var userKey = keys.forDownload();
        // DB 조회가 중간에 실패하면 부분 CSV가 200으로 확정되므로, 완료된 파일만 응답에 쓴다.
        var file = Files.createTempFile("pabom-export-", ".csv");
        try {
            try (var writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                service.write(user.userId(), query, userKey, new CsvWriter(writer));
            }
            long length = Files.size(file);
            try (var input = Files.newInputStream(file, StandardOpenOption.DELETE_ON_CLOSE)) {
                response.setContentType("text/csv; charset=UTF-8");
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=pabom_%s_%s_%s.csv"
                        .formatted(type, query.from(), query.to()));
                response.setContentLengthLong(length);
                input.transferTo(response.getOutputStream());
                response.flushBuffer();
            }
        } catch (IOException | RuntimeException exception) {
            if (!response.isCommitted()) {
                response.reset();
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                throw exception;
            }
            // 응답 확정 이후에는 JSON을 섞지 않는다. 클라이언트는 Content-Length로 전송 누락을 판별할 수 있다.
            log.warn("Admin CSV transfer interrupted. adminId={} type={} error={}",
                    user.userId(), query.type(), exception.getClass().getSimpleName());
        } finally {
            try {
                Files.deleteIfExists(file);
            } catch (IOException exception) {
                log.warn("Admin CSV temporary file cleanup failed. adminId={} type={}", user.userId(), query.type());
            }
        }
    }
}
