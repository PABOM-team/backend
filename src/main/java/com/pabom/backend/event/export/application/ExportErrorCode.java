package com.pabom.backend.event.export.application;

import com.pabom.backend.global.error.BaseErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ExportErrorCode implements BaseErrorCode {
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "관리자 권한이 필요합니다."),
    EXPORT_TYPE_INVALID(HttpStatus.BAD_REQUEST, "EXPORT_TYPE_INVALID", "지원하지 않는 내보내기 유형입니다."),
    DATE_RANGE_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "DATE_RANGE_INVALID", "조회 기간은 시작일과 종료일을 포함해 최대 62일입니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;
}
