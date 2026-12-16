package com.pabom.backend.auth.application.service;

import com.pabom.backend.auth.application.port.ServiceTokenPort.IssuedRefreshToken;
import com.pabom.backend.auth.application.port.ServiceTokenPort.IssuedToken;
import com.pabom.backend.auth.application.port.ServiceTokenPort;
import com.pabom.backend.auth.application.result.OAuthLoginCompletionResult;
import com.pabom.backend.auth.application.result.OAuthLoginResult;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.event.application.service.ServerEventRecorder;
import com.pabom.backend.event.domain.type.EventType;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.user.application.service.TemporaryNicknameGenerator;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.entity.RefreshToken;
import com.pabom.backend.user.domain.repository.RefreshTokenRepository;
import com.pabom.backend.user.domain.repository.UserRepository;
import com.pabom.backend.user.domain.type.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class OAuthLoginCompletionService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final ServerEventRecorder serverEvents;
    private final ServiceTokenPort tokenProvider;
    private final TemporaryNicknameGenerator nicknameGenerator;
    private final Clock clock;

    public OAuthLoginCompletionService(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            ServerEventRecorder serverEvents,
            ServiceTokenPort tokenProvider,
            TemporaryNicknameGenerator nicknameGenerator,
            Clock clock
    ) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.serverEvents = serverEvents;
        this.tokenProvider = tokenProvider;
        this.nicknameGenerator = nicknameGenerator;
        this.clock = clock;
    }

    @Transactional
    public OAuthLoginCompletionResult complete(OAuthLoginResult socialLogin) {
        if (socialLogin.email() == null || socialLogin.email().isBlank()) {
            throw new BusinessException(AuthErrorCode.SOCIAL_EMAIL_REQUIRED);
        }

        Instant loginAt = clock.instant();
        UserLookup lookup = findOrCreateUser(socialLogin, loginAt);
        lookup.user().recordLogin(socialLogin.email(), loginAt);
        User user = userRepository.save(lookup.user());
        serverEvents.record(EventType.LOGIN_SUCCEEDED, user.getId(), loginAt,
                Map.of("is_new_user", lookup.newUser()));

        if (user.getStatus() == UserStatus.PENDING_TERMS) {
            IssuedToken signupToken = tokenProvider.issueSignupToken(user.getId(), loginAt);
            return OAuthLoginCompletionResult.signup(
                    signupToken.value(),
                    signupToken.expiresIn(),
                    lookup.newUser(),
                    user
            );
        }

        IssuedToken accessToken = tokenProvider.issueAccessToken(user.getId(), loginAt);
        IssuedRefreshToken refreshToken = tokenProvider.issueRefreshToken(user.getId(), loginAt);
        refreshTokenRepository.save(new RefreshToken(
                refreshToken.hash(),
                user.getId(),
                refreshToken.familyId(),
                refreshToken.issuedAt(),
                refreshToken.expiresAt()
        ));
        return OAuthLoginCompletionResult.access(
                accessToken.value(),
                accessToken.expiresIn(),
                refreshToken.value(),
                refreshToken.expiresIn(),
                user
        );
    }

    private UserLookup findOrCreateUser(OAuthLoginResult socialLogin, Instant loginAt) {
        return userRepository
                .findByProviderAndProviderIdForUpdate(socialLogin.provider(), socialLogin.providerId())
                .map(user -> new UserLookup(user, false))
                .orElseGet(() -> {
                    String nickname = StringUtils.hasText(socialLogin.nickname())
                            ? socialLogin.nickname()
                            : nicknameGenerator.generate();
                    User user = User.pending(
                            socialLogin.provider(),
                            socialLogin.providerId(),
                            nickname,
                            loginAt
                    );
                    return new UserLookup(user, true);
                });
    }

    private record UserLookup(User user, boolean newUser) {
    }
}
