package com.pabom.backend.auth.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.pabom.backend.auth.application.command.OAuthCallbackCommand;
import com.pabom.backend.auth.application.command.OAuthTokenLoginCommand;
import com.pabom.backend.auth.application.port.GoogleOAuthClientPort;
import com.pabom.backend.auth.application.result.OAuthAuthorizationResult;
import com.pabom.backend.auth.application.result.OAuthLoginResult;
import com.pabom.backend.auth.domain.model.OAuthClientType;
import com.pabom.backend.auth.domain.model.OAuthState;
import com.pabom.backend.auth.domain.model.SocialUserInfo;
import com.pabom.backend.global.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GoogleOAuthServiceTest {

    private final GoogleOAuthClientPort googleOAuthClient = mock(GoogleOAuthClientPort.class);
    private GoogleOAuthService googleOAuthService;

    @BeforeEach
    void setUp() {
        googleOAuthService = new GoogleOAuthService(googleOAuthClient);
    }

    @Test
    void issuesAuthorizationUrlWithGeneratedState() {
        given(googleOAuthClient.createAuthorizationUrl(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(OAuthClientType.WEB)
        ))
                .willAnswer(invocation -> "https://accounts.google.com/o/oauth2/v2/auth?state="
                        + invocation.getArgument(0, String.class));

        OAuthAuthorizationResult result = googleOAuthService.issueAuthorizationUrl(null);

        assertThat(result.state()).isNotBlank().doesNotContain(".");
        assertThat(result.authorizationUrl()).endsWith(result.state());
    }

    @Test
    void issuesAppAuthorizationUrlWithAppRedirectInState() {
        given(googleOAuthClient.createAuthorizationUrl(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq(OAuthClientType.APP)
        )).willAnswer(invocation -> "https://provider.example/authorize?state="
                + invocation.getArgument(0, String.class));

        OAuthAuthorizationResult result = googleOAuthService.issueAuthorizationUrl("pabom://auth/callback/google");

        OAuthState state = OAuthState.parse(result.state());
        assertThat(state.clientType()).isEqualTo(OAuthClientType.APP);
        assertThat(state.appRedirectUri()).isEqualTo("pabom://auth/callback/google");
        assertThat(result.authorizationUrl()).endsWith(result.state());
    }

    @Test
    void exchangesCodeWithAppRedirectUriWhenStateIsAppState() {
        String appState = OAuthState.app("pabom-dev://auth/callback/google").value();
        given(googleOAuthClient.authenticate("authorization-code", OAuthClientType.APP))
                .willReturn(SocialUserInfo.google("123456", "파봄", "user@example.com"));

        OAuthLoginResult result = googleOAuthService.login(
                new OAuthCallbackCommand("authorization-code", appState, appState)
        );

        assertThat(result.providerId()).isEqualTo("123456");
    }

    @Test
    void returnsGoogleUserInfoWhenStateMatches() {
        given(googleOAuthClient.authenticate("authorization-code", OAuthClientType.WEB))
                .willReturn(SocialUserInfo.google("123456", "파봄", "user@example.com"));

        OAuthLoginResult result = googleOAuthService.login(
                new OAuthCallbackCommand("authorization-code", "state", "state")
        );

        assertThat(result.provider().name()).isEqualTo("GOOGLE");
        assertThat(result.providerId()).isEqualTo("123456");
        assertThat(result.nickname()).isEqualTo("파봄");
        assertThat(result.email()).isEqualTo("user@example.com");
    }

    @Test
    void rejectsCallbackWhenStateDoesNotMatch() {
        OAuthCallbackCommand command = new OAuthCallbackCommand(
                "authorization-code",
                "expected-state",
                "tampered-state"
        );

        assertThatThrownBy(() -> googleOAuthService.login(command))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception)
                        .errorCode()
                        .getCode()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    void returnsGoogleUserInfoForSdkToken() {
        given(googleOAuthClient.authenticateWithIdToken("sdk-id-token"))
                .willReturn(SocialUserInfo.google("123456", "파봄", "user@example.com"));

        OAuthLoginResult result = googleOAuthService.loginWithToken(new OAuthTokenLoginCommand(null, "sdk-id-token"));

        assertThat(result.provider().name()).isEqualTo("GOOGLE");
        assertThat(result.providerId()).isEqualTo("123456");
        assertThat(result.nickname()).isEqualTo("파봄");
        assertThat(result.email()).isEqualTo("user@example.com");
    }

    @Test
    void rejectsTokenLoginWithoutIdToken() {
        assertThatThrownBy(() -> googleOAuthService.loginWithToken(new OAuthTokenLoginCommand("sdk-id-token", null)))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception)
                        .errorCode()
                        .getCode()).isEqualTo("VALIDATION_FAILED"));
        verifyNoInteractions(googleOAuthClient);
    }
}
