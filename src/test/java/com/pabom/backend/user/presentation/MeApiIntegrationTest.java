package com.pabom.backend.user.presentation;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.auth.infrastructure.token.JwtFactory;
import com.pabom.backend.auth.infrastructure.token.ServiceTokenProvider;
import com.pabom.backend.auth.infrastructure.token.TokenType;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.type.AccountType;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MeApiIntegrationTest {

    @Autowired MockMvc mockMvc;
    @Autowired UserJpaRepository users;
    @Autowired ServiceTokenProvider tokens;
    @Autowired JwtFactory jwtFactory;
    @Autowired Clock clock;

    @Test
    void blocksWithdrawnUserWhenOldAccessTokenIsReused() throws Exception {
        User user = User.pending(OAuthProvider.GOOGLE, "api-rejoin", "테스트", clock.instant());
        user.activate(clock.instant());
        user = users.saveAndFlush(user);
        String accessToken = tokens.issueAccessToken(user.getId(), clock.instant()).value();

        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success.data.role").value("USER"));
        mockMvc.perform(delete("/api/v1/users/me")
                        .header(HttpHeaders.ORIGIN, "http://localhost:3000")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirm\":true}"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("USER_WITHDRAWN"));
    }

    @Test
    void exposesNoAccountTypeMutationForAnAuthenticatedUser() throws Exception {
        Instant now = clock.instant();
        User user = users.saveAndFlush(User.pending(OAuthProvider.GOOGLE, "type-mutation", "테스트", now));
        String accessToken = tokens.issueAccessToken(user.getId(), now).value();

        mockMvc.perform(patch("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountType":"EVAL","account_type":"EVAL","test_cohort":"BETA_2","role":"ADMIN"}
                                """))
                .andExpect(result -> assertThat(result.getResolvedException())
                        .isInstanceOf(org.springframework.web.HttpRequestMethodNotSupportedException.class));
        assertThat(users.findById(user.getId()).orElseThrow().getAccountType()).isEqualTo(AccountType.GENERAL);
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(jsonPath("$.success.data.role").value("USER"))
                .andExpect(jsonPath("$.success.data.accountType").doesNotExist());
    }

    @Test
    void distinguishesMissingExpiredAndForgedAccessTokens() throws Exception {
        Instant issuedAt = clock.instant().minusSeconds(3600);
        String expired = jwtFactory.create(1L, TokenType.ACCESS, issuedAt,
                issuedAt.plusSeconds(60));

        mockMvc.perform(get("/api/v1/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));
        mockMvc.perform(get("/api/v1/users/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer forged.token.value"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_INVALID"));
    }
}
