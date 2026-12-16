package com.pabom.backend.careguideline.domain.error;

import com.pabom.backend.global.error.BaseErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum CareGuidelineErrorCode implements BaseErrorCode {
    ADMIN_REQUIRED(HttpStatus.FORBIDDEN, "ADMIN_REQUIRED", "관리자 권한이 필요합니다."),
    GUIDELINE_IMPORT_INVALID(HttpStatus.BAD_REQUEST, "GUIDELINE_IMPORT_INVALID", "가이드라인 CSV 검증에 실패했습니다."),
    GUIDELINE_VERSION_DUPLICATED(HttpStatus.CONFLICT, "GUIDELINE_VERSION_DUPLICATED", "이미 등록된 가이드라인 버전입니다."),
    GUIDELINE_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND, "GUIDELINE_VERSION_NOT_FOUND", "가이드라인 버전을 찾을 수 없습니다."),
    GUIDELINE_VERSION_NOT_PUBLISHED(HttpStatus.CONFLICT, "GUIDELINE_VERSION_NOT_PUBLISHED", "게시된 가이드라인에만 환경 기준표를 적재할 수 있습니다."),
    ENVIRONMENT_STANDARDS_ALREADY_IMPORTED(HttpStatus.CONFLICT, "ENVIRONMENT_STANDARDS_ALREADY_IMPORTED", "해당 가이드라인 버전에 환경 기준표가 이미 등록되어 있습니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;
}
