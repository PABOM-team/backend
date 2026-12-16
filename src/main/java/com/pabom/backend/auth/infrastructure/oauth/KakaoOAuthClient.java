package com.pabom.backend.auth.infrastructure.oauth;

import com.pabom.backend.auth.application.port.KakaoOAuthClientPort;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.auth.domain.exception.InvalidSocialUserInfoException;
import com.pabom.backend.auth.domain.model.OAuthClientType;
import com.pabom.backend.auth.domain.model.SocialUserInfo;
import com.pabom.backend.auth.infrastructure.oauth.dto.KakaoAccessTokenInfoResponse;
import com.pabom.backend.auth.infrastructure.oauth.dto.KakaoTokenResponse;
import com.pabom.backend.auth.infrastructure.oauth.dto.KakaoUserInfoResponse;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.error.GlobalErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
@RequiredArgsConstructor
public class KakaoOAuthClient implements KakaoOAuthClientPort {

    private static final String AUTHORIZATION_URL = "https://kauth.kakao.com/oauth/authorize";
    private static final String TOKEN_URL = "https://kauth.kakao.com/oauth/token";
    private static final String USER_INFO_URL = "https://kapi.kakao.com/v2/user/me";
    private static final String ACCESS_TOKEN_INFO_URL = "https://kapi.kakao.com/v1/user/access_token_info";
    private static final String REQUIRED_SCOPES = "profile_nickname,account_email";
    private static final String CALLBACK_PATH = "/api/v1/auth/kakao/callback";
    private static final String APP_CALLBACK_PATH = "/api/v1/auth/kakao/app-callback";

    private final RestTemplate restTemplate;
    private final KakaoOAuthProperties properties;

    @Override
    public String createAuthorizationUrl(String state, OAuthClientType clientType) {
        validateConfiguration(clientType);
        return UriComponentsBuilder.fromUriString(AUTHORIZATION_URL)
                .queryParam("client_id", properties.clientId())
                .queryParam("redirect_uri", redirectUri(clientType))
                .queryParam("response_type", "code")
                .queryParam("scope", REQUIRED_SCOPES)
                .queryParam("state", state)
                .build()
                .encode()
                .toUriString();
    }

    @Override
    public SocialUserInfo authenticate(String authorizationCode, OAuthClientType clientType) {
        validateConfiguration(clientType);
        try {
            String accessToken = exchangeCode(authorizationCode, redirectUri(clientType));
            return fetchUserInfo(accessToken);
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new BusinessException(AuthErrorCode.KAKAO_UNAVAILABLE, exception);
        }
    }

    @Override
    public SocialUserInfo authenticateWithAccessToken(String accessToken) {
        validateAppIdConfiguration();
        try {
            KakaoAccessTokenInfoResponse tokenInfo = requestAccessTokenInfo(accessToken);
            if (tokenInfo == null
                    || tokenInfo.id() == null
                    || tokenInfo.appId() == null
                    || !properties.appId().trim().equals(tokenInfo.appId().toString())) {
                throw new BusinessException(AuthErrorCode.INVALID_SOCIAL_TOKEN);
            }
            SocialUserInfo userInfo = fetchUserInfo(accessToken);
            if (!tokenInfo.id().toString().equals(userInfo.providerId())) {
                throw new BusinessException(AuthErrorCode.INVALID_SOCIAL_TOKEN);
            }
            return userInfo;
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new BusinessException(AuthErrorCode.KAKAO_UNAVAILABLE, exception);
        }
    }

    private SocialUserInfo fetchUserInfo(String accessToken) {
        KakaoUserInfoResponse userInfo = requestUserInfo(accessToken);
        if (userInfo == null || userInfo.id() == null) {
            throw new InvalidSocialUserInfoException("카카오 회원번호가 없습니다.");
        }
        return SocialUserInfo.kakao(
                userInfo.id().toString(),
                userInfo.nickname(),
                userInfo.email()
        );
    }

    private KakaoAccessTokenInfoResponse requestAccessTokenInfo(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        try {
            return restTemplate.exchange(
                    ACCESS_TOKEN_INFO_URL,
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    KakaoAccessTokenInfoResponse.class
            ).getBody();
        } catch (HttpClientErrorException exception) {
            throw new BusinessException(AuthErrorCode.INVALID_SOCIAL_TOKEN, exception);
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw new BusinessException(AuthErrorCode.KAKAO_UNAVAILABLE, exception);
        }
    }

    private String exchangeCode(String authorizationCode, String redirectUri) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", properties.clientId());
        form.add("redirect_uri", redirectUri);
        form.add("code", authorizationCode);
        if (StringUtils.hasText(properties.clientSecret())) {
            form.add("client_secret", properties.clientSecret());
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        try {
            KakaoTokenResponse response = restTemplate.postForObject(
                    TOKEN_URL,
                    new HttpEntity<>(form, headers),
                    KakaoTokenResponse.class
            );
            if (response == null || !StringUtils.hasText(response.accessToken())) {
                throw new IllegalStateException("카카오 토큰 응답에 Access Token이 없습니다.");
            }
            return response.accessToken();
        } catch (HttpClientErrorException exception) {
            throw new BusinessException(AuthErrorCode.KAKAO_CODE_INVALID, exception);
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw new BusinessException(AuthErrorCode.KAKAO_UNAVAILABLE, exception);
        }
    }

    private KakaoUserInfoResponse requestUserInfo(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        try {
            return restTemplate.exchange(
                    USER_INFO_URL,
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    KakaoUserInfoResponse.class
            ).getBody();
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw new BusinessException(AuthErrorCode.KAKAO_UNAVAILABLE, exception);
        }
    }

    private String redirectUri(OAuthClientType clientType) {
        return clientType == OAuthClientType.APP ? properties.appRedirectUri() : properties.redirectUri();
    }

    private void validateConfiguration(OAuthClientType clientType) {
        String redirectUri = redirectUri(clientType);
        String callbackPath = clientType == OAuthClientType.APP ? APP_CALLBACK_PATH : CALLBACK_PATH;
        if (!StringUtils.hasText(properties.clientId())
                || !StringUtils.hasText(redirectUri)
                || !redirectUri.endsWith(callbackPath)) {
            throw new BusinessException(GlobalErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    private void validateAppIdConfiguration() {
        if (!StringUtils.hasText(properties.appId())) {
            throw new BusinessException(GlobalErrorCode.INTERNAL_SERVER_ERROR);
        }
    }
}
