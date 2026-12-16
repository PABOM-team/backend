package com.pabom.backend.event.application.service;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.event.application.dto.EventBatch;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.event.application.dto.EventBatchResult;
import com.pabom.backend.event.application.dto.EventBatchResult.Reason;
import com.pabom.backend.event.application.dto.EventBatchResult.Rejected;
import com.pabom.backend.event.domain.entity.LoginEvent;
import com.pabom.backend.event.domain.policy.EventCollectionPolicy;
import com.pabom.backend.event.domain.policy.EventValidationPolicy;
import com.pabom.backend.event.domain.type.EventSource;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.event.infrastructure.persistence.ClientEventWriter;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class EventCollectionService {

    private final EventRateLimiter rateLimiter;
    private final ClientEventWriter writer;
    private final UserRepository users;

    public EventBatchResult collect(EventBatch batch, Long userId, Instant receivedAt) {
        if (userId == null) {
            throw new BusinessException(AuthErrorCode.AUTH_REQUIRED);
        }
        var user = users.findById(userId)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.TOKEN_INVALID));
        if (user.isWithdrawn()) {
            throw new BusinessException(AuthErrorCode.USER_WITHDRAWN);
        }
        rateLimiter.acquire(batch.deviceId(), batch.sessionId(), receivedAt);
        int accepted = 0;
        int duplicated = 0;
        var rejected = new ArrayList<Rejected>();
        var seen = new HashSet<UUID>();

        // 개별 검증 실패는 해당 항목만 집계하고 다른 항목의 처리를 계속한다.
        for (var item : batch.events()) {
            EventType type = EventType.fromName(item.name());
            Reason reason = rejection(type, item);
            if (reason != null) {
                rejected.add(new Rejected(item.eventId(), reason));
                continue;
            }
            if (!seen.add(item.eventId())) {
                duplicated++;
                continue;
            }
            try {
                Instant occurredAt = item.occurredAt().toInstant();
                boolean clockSkew = EventValidationPolicy.hasClockSkew(occurredAt, receivedAt);
                // 오차가 큰 단말 시각으로 사용일이나 이벤트 순서가 왜곡되지 않게 서버 시각으로 집계한다.
                writer.insert(LoginEvent.client(type, item.eventId(), userId, clockSkew ? receivedAt : occurredAt,
                        receivedAt, batch.deviceId(), batch.sessionId(), item.screenId(), batch.appVersion(),
                        batch.platform(), clockSkew, EventValidationPolicy.sanitize(type, item.props())));
                accepted++;
            } catch (DataIntegrityViolationException exception) {
                if (!isDuplicateUid(exception)) {
                    throw exception;
                }
                duplicated++;
            }
        }
        return new EventBatchResult(accepted, duplicated, rejected);
    }

    private Reason rejection(EventType type, EventBatch.Item item) {
        // 서버에서 확정된 성공 이벤트는 클라이언트가 대신 기록할 수 없다.
        if (type == null || type.source() != EventSource.CLIENT || !EventCollectionPolicy.isEnabled(type)) {
            return Reason.UNKNOWN_EVENT;
        }
        return item.props() == null || item.props().isNull() || item.props().isObject()
                ? null : Reason.INVALID_PROPS;
    }

    private boolean isDuplicateUid(DataIntegrityViolationException exception) {
        // 동시 재전송은 DB 제약으로 판별하며 다른 제약조건이나 일반 DB 오류는 그대로 전파한다.
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                String constraint = violation.getConstraintName();
                return constraint != null && constraint.toLowerCase(Locale.ROOT).contains("uk_events_event_uid");
            }
        }
        return false;
    }
}
