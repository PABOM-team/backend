package com.pabom.backend.handover.domain;

import com.pabom.backend.global.error.BaseErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum HandoverError implements BaseErrorCode {
    HANDOVER_RECORD_REQUIRED(HttpStatus.BAD_REQUEST, "선택한 기간 내 인계할 관리 기록이 없습니다."),
    HANDOVER_NOT_FOUND(HttpStatus.NOT_FOUND, "인계 카드를 찾을 수 없습니다."),
    HANDOVER_ALREADY_ACCEPTED(HttpStatus.CONFLICT, "이미 수락된 인계 카드입니다."),
    HANDOVER_NOT_ACTIVE(HttpStatus.CONFLICT, "사용할 수 있는 인계 카드가 아닙니다."),
    TERMS_NOT_AGREED(HttpStatus.FORBIDDEN, "필수 약관에 모두 동의해야 합니다."),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "인계 카드 조회 요청 제한을 초과했습니다.");

    private final HttpStatus status;
    private final String message;

    @Override
    public String getCode() { return name(); }
}
