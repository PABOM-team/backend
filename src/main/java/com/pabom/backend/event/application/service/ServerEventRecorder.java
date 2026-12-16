package com.pabom.backend.event.application.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserStatus;
import com.pabom.backend.event.domain.entity.LoginEvent;
import com.pabom.backend.event.domain.policy.EventCollectionPolicy;
import com.pabom.backend.event.domain.repository.LoginEventRepository;
import com.pabom.backend.event.domain.type.EventSource;
import com.pabom.backend.event.domain.type.EventType;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ServerEventRecorder {

    private final LoginEventRepository events;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final UserRepository users;

    // 업무 저장과 같은 트랜잭션에서 기록해 실패나 롤백 시 성공 이벤트도 함께 취소한다.
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(EventType type, Long userId, Instant occurredAt, Map<String, ?> props) {
        if (!EventCollectionPolicy.isEnabled(type)) {
            return;
        }
        if (type.source() != EventSource.SERVER || !type.allowedKeys().containsAll(props.keySet())) {
            throw new IllegalArgumentException("서버 이벤트 정의에 맞지 않습니다.");
        }
        // 탈퇴가 먼저 완료되면 업무와 함께 취소하고, 이벤트가 먼저 저장되면 탈퇴 정리 대상에 포함된다.
        if (userId == null) {
            throw new BusinessException(AuthErrorCode.AUTH_REQUIRED);
        }
        // 업무의 FK가 이미 공유 잠금을 잡을 수 있으므로 배타 잠금으로 승격하지 않는다.
        users.findByIdAndStatusNotForShare(userId, UserStatus.WITHDRAWN)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.USER_WITHDRAWN));
        events.save(LoginEvent.server(type, userId, occurredAt, clock.instant(), mapper.valueToTree(props)));
    }
}
