package com.pabom.backend.event.domain.error;

import com.pabom.backend.global.error.BaseErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum EventErrorCode implements BaseErrorCode {
    EVENT_BATCH_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "EVENT_BATCH_TOO_LARGE", "이벤트 전송 허용 크기를 초과했습니다."),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "이벤트 전송 요청이 너무 많습니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;
}
