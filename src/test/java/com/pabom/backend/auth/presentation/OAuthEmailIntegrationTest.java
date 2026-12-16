package com.pabom.backend.auth.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pabom.backend.auth.application.port.GoogleOAuthClientPort;
import com.pabom.backend.auth.application.port.KakaoOAuthClientPort;
import com.pabom.backend.auth.domain.model.OAuthClientType;
import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.auth.domain.model.SocialUserInfo;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OAuthEmailIntegrationTest {

    private static final String PROVIDER_ID = "missing-email";

    @Autowired MockMvc mockMvc;
    @Autowired UserJpaRepository users;
    @MockitoBean KakaoOAuthClientPort kakao;
    @MockitoBean GoogleOAuthClientPort google;

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsMissingEmailForKakaoAndGoogleCallbacks(String email) throws Exception {
        given(kakao.authenticate("code", OAuthClientType.WEB))
                .willReturn(SocialUserInfo.kakao(PROVIDER_ID, null, email));
        given(google.authenticate("code", OAuthClientType.WEB))
                .willReturn(SocialUserInfo.google(PROVIDER_ID, null, email));

        assertEmailRequired(callback("kakao"), "/api/v1/auth/kakao/callback");
        assertEmailRequired(callback("google"), "/api/v1/auth/google/callback");
        assertNoUserCreated();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void rejectsMissingEmailForKakaoAndGoogleSdkTokens(String email) throws Exception {
        given(kakao.authenticateWithAccessToken("token"))
                .willReturn(SocialUserInfo.kakao(PROVIDER_ID, null, email));
        given(google.authenticateWithIdToken("token"))
                .willReturn(SocialUserInfo.google(PROVIDER_ID, null, email));

        assertEmailRequired(tokenLogin("kakao", "accessToken"), "/api/v1/auth/kakao/token");
        assertEmailRequired(tokenLogin("google", "idToken"), "/api/v1/auth/google/token");
        assertNoUserCreated();
    }

    private ResultActions callback(String provider) throws Exception {
        return mockMvc.perform(get("/api/v1/auth/{provider}/callback", provider)
                .param("code", "code")
                .param("state", "state")
                .cookie(new Cookie(provider + "_oauth_state", "state")));
    }

    private ResultActions tokenLogin(String provider, String tokenField) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/{provider}/token", provider)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"%s\":\"token\"}".formatted(tokenField)));
    }

    private void assertEmailRequired(ResultActions result, String path) throws Exception {
        result.andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.resultType").value("FAIL"))
                .andExpect(jsonPath("$.error.code").value("SOCIAL_EMAIL_REQUIRED"))
                .andExpect(jsonPath("$.error.message").value("소셜 로그인에 이메일 제공이 필요합니다."))
                .andExpect(jsonPath("$.meta.path").value(path))
                .andExpect(cookie().doesNotExist("pabom_rt"));
    }

    private void assertNoUserCreated() {
        assertThat(users.findByProviderAndProviderId(OAuthProvider.KAKAO, PROVIDER_ID)).isEmpty();
        assertThat(users.findByProviderAndProviderId(OAuthProvider.GOOGLE, PROVIDER_ID)).isEmpty();
    }
}
