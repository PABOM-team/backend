package com.pabom.backend.handover.presentation;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.response.ApiResponseBody;
import com.pabom.backend.global.security.AuthUser;
import com.pabom.backend.global.security.JwtAuthenticationFilter;
import com.pabom.backend.handover.application.HandoverService;
import com.pabom.backend.handover.domain.HandoverStatus;
import com.pabom.backend.handover.presentation.HandoverDtos.*;
import com.pabom.backend.handover.presentation.docs.HandoverControllerDocs;
import com.pabom.backend.pet.domain.entity.Pet.RegistrationSource;
import com.pabom.backend.pet.presentation.response.PetResponse;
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
public class HandoverController implements HandoverControllerDocs {
    private final HandoverService service;
    private final HandoverRateLimiter limiter;

    @Override
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponseBody<Created> create(@Valid @RequestBody CreateRequest body,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        return ApiResponseBody.success(service.create(requireAuth(user, request), body), request);
    }

    @Override
    @GetMapping("/{code}")
    public ApiResponseBody<Preview> preview(
            @PathVariable String code, @AuthenticationPrincipal AuthUser user,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Robots-Tag", "noindex");
        limiter.acquire(request.getRemoteAddr());
        return ApiResponseBody.success(service.preview(code, user == null ? null : user.userId()), request);
    }

    @Override
    @PostMapping("/{code}/accept")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponseBody<AcceptResponse> accept(
            @PathVariable String code, @Valid @RequestBody AcceptRequest body,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        var result = service.accept(code, requireAuth(user, request), body);
        var pet = new AcceptedPet(PetResponse.from(result.pet()), RegistrationSource.HANDOVER, AcquisitionType.RECEIVED);
        var routines = result.routines().stream()
                .map(item -> new AcceptedRoutine(item, item.routineId(), item.cycleSource())).toList();
        return ApiResponseBody.success(new AcceptResponse(pet, routines, result.routinesImported()), request);
    }

    @Override
    @GetMapping
    public ApiResponseBody<Sent> list(
            @RequestParam(required = false) HandoverStatus status,
            @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        return ApiResponseBody.success(service.list(requireAuth(user, request), status), request);
    }

    @Override
    @DeleteMapping("/{code}")
    public ApiResponseBody<Revoked> revoke(
            @PathVariable String code, @AuthenticationPrincipal AuthUser user, HttpServletRequest request) {
        return ApiResponseBody.success(service.revoke(requireAuth(user, request), code), request);
    }

    private Long requireAuth(AuthUser user, HttpServletRequest request) {
        if (user != null) return user.userId();
        Object authenticationError = request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE);
        throw new BusinessException(authenticationError instanceof BaseErrorCode error ? error : AuthErrorCode.AUTH_REQUIRED);
    }
}
