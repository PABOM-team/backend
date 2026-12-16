package com.pabom.backend.event.infrastructure.persistence;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.event.domain.entity.LoginEvent;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.domain.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
public class ClientEventWriter {

    private final LoginEventJpaRepository events;
    private final UserRepository users;

    // UNIQUE 충돌 시 해당 항목의 트랜잭션만 롤백해 같은 배치의 다음 항목을 계속 저장한다.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void insert(LoginEvent event) {
        // 탈퇴와 사용자 행을 기준으로 순서를 맞추고, 탈퇴한 사용자의 토큰으로 다시 연결하지 않는다.
        Long userId = event.getUserId();
        if (userId == null) {
            throw new BusinessException(AuthErrorCode.AUTH_REQUIRED);
        }
        var user = users.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.TOKEN_INVALID));
        if (user.isWithdrawn()) {
            throw new BusinessException(AuthErrorCode.USER_WITHDRAWN);
        }
        events.saveAndFlush(event);
    }
}
