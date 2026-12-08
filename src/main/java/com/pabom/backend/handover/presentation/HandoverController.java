package com.pabom.backend.handover.presentation;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.config.SwaggerConfig;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.global.security.JwtAuthenticationFilter;
import com.pabom.backend.handover.application.HandoverService;
import com.pabom.backend.handover.domain.HandoverStatus;
import com.pabom.backend.handover.presentation.HandoverDtos.*;
import com.pabom.backend.pet.domain.entity.Pet.RegistrationSource;
import com.pabom.backend.pet.presentation.response.PetResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(value = "/api/v1/handover-cards", produces = "application/json")
@RequiredArgsConstructor
@Tag(name = "Handover", description = "인계 카드 생성, 미리보기, 수락, 보낸 목록 및 취소")
public class HandoverController {
    private final HandoverService service;
    private final HandoverRateLimiter limiter;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "인계 카드 생성",
            description = "새 카드의 handoverDate가 KST 기준 과거이면 400 VALIDATION_FAILED를 반환합니다. 유효기간은 발급 시각부터 7일입니다.",
            security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    public ApiResponseBody<Created> create(@Valid @RequestBody CreateRequest body,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        return ApiResponseBody.success(service.create(requireAuth(user, request), body), request);
    }

    @GetMapping("/{code}")
    @Operation(summary = "인계 카드 미리보기", description = "Bearer 인증은 선택입니다. 종료 카드에는 상태만 제공됩니다.")
    public ApiResponseBody<Preview> preview(
            @Parameter(description = "대소문자를 구분하는 12자리 인계 코드", example = "Xk7mPq2RtYzA")
            @PathVariable String code, @AuthenticationPrincipal AuthUser user,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Robots-Tag", "noindex");
        limiter.acquire(request.getRemoteAddr());
        return ApiResponseBody.success(service.preview(code, user == null ? null : user.userId()), request);
    }

    @PostMapping("/{code}/accept")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "인계 카드 수락 및 개체 등록", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    public ApiResponseBody<AcceptResponse> accept(
            @Parameter(description = "대소문자를 구분하는 12자리 인계 코드", example = "Xk7mPq2RtYzA")
            @PathVariable String code, @Valid @RequestBody AcceptRequest body,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        var result = service.accept(code, requireAuth(user, request), body);
        var pet = new AcceptedPet(PetResponse.from(result.pet()), RegistrationSource.HANDOVER, AcquisitionType.RECEIVED);
        var routines = result.routines().stream()
                .map(item -> new AcceptedRoutine(item, item.routineId(), item.cycleSource())).toList();
        return ApiResponseBody.success(new AcceptResponse(pet, routines, result.routinesImported()), request);
    }

    @GetMapping
    @Operation(summary = "보낸 인계 카드 목록", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    public ApiResponseBody<Sent> list(
            @Parameter(description = "상태 필터. 생략하면 전체 조회합니다.")
            @RequestParam(required = false) HandoverStatus status,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        return ApiResponseBody.success(service.list(requireAuth(user, request), status), request);
    }

    @DeleteMapping("/{code}")
    @Operation(summary = "인계 카드 취소", security = @SecurityRequirement(name = SwaggerConfig.AUTHORIZATION))
    public ApiResponseBody<Revoked> revoke(
            @Parameter(description = "대소문자를 구분하는 12자리 인계 코드", example = "Xk7mPq2RtYzA")
            @PathVariable String code, @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        return ApiResponseBody.success(service.revoke(requireAuth(user, request), code), request);
    }

    private Long requireAuth(AuthUser user, HttpServletRequest request) {
        if (user != null) return user.userId();
        Object authenticationError = request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE);
        throw new BusinessException(authenticationError instanceof BaseErrorCode error ? error : AuthErrorCode.AUTH_REQUIRED);
    }
}
