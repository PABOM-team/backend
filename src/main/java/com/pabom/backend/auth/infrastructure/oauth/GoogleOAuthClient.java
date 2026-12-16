package com.pabom.backend.auth.infrastructure.oauth;

import com.pabom.backend.auth.application.port.GoogleOAuthClientPort;
import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.auth.domain.exception.InvalidSocialUserInfoException;
import com.pabom.backend.auth.domain.model.OAuthClientType;
import com.pabom.backend.auth.domain.model.SocialUserInfo;
import com.pabom.backend.auth.infrastructure.oauth.dto.GoogleTokenResponse;
import com.pabom.backend.auth.infrastructure.oauth.dto.GoogleUserInfoResponse;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.error.GlobalErrorCode;
import java.util.Collection;
import java.util.Set;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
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
public class GoogleOAuthClient implements GoogleOAuthClientPort {

    private static final String AUTHORIZATION_URL = "https://accounts.google.com/o/oauth2/v2/auth";
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String USER_INFO_URL = "https://openidconnect.googleapis.com/v1/userinfo";
    private static final String REQUIRED_SCOPES = "openid profile email";
    private static final String CALLBACK_PATH = "/api/v1/auth/google/callback";
    private static final String APP_CALLBACK_PATH = "/api/v1/auth/google/app-callback";
    private static final String JWK_SET_URL = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> ALLOWED_ISSUERS = Set.of(
            "accounts.google.com",
            "https://accounts.google.com"
    );

    private final RestTemplate restTemplate;
    private final GoogleOAuthProperties properties;
    private final JwtDecoder idTokenDecoder;

    public GoogleOAuthClient(RestTemplate restTemplate, GoogleOAuthProperties properties) {
        this.restTemplate = restTemplate;
        this.properties = properties;
        this.idTokenDecoder = createIdTokenDecoder(restTemplate, properties);
    }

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
            GoogleUserInfoResponse userInfo = requestUserInfo(accessToken);
            if (userInfo == null || !StringUtils.hasText(userInfo.sub())) {
                throw new InvalidSocialUserInfoException("구글 회원 식별자가 없습니다.");
            }
            return SocialUserInfo.google(userInfo.sub(), userInfo.name(), userInfo.email());
        } catch (BusinessException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new BusinessException(AuthErrorCode.GOOGLE_UNAVAILABLE, exception);
        }
    }

    @Override
    public SocialUserInfo authenticateWithIdToken(String idToken) {
        if (!StringUtils.hasText(properties.clientId())) {
            throw new BusinessException(GlobalErrorCode.INTERNAL_SERVER_ERROR);
        }
        try {
            Jwt jwt = idTokenDecoder.decode(idToken);
            if (!StringUtils.hasText(jwt.getSubject())) {
                throw new BusinessException(AuthErrorCode.INVALID_SOCIAL_TOKEN);
            }
            return SocialUserInfo.google(
                    jwt.getSubject(),
                    jwt.getClaimAsString("name"),
                    jwt.getClaimAsString("email")
            );
        } catch (BadJwtException exception) {
            throw new BusinessException(AuthErrorCode.INVALID_SOCIAL_TOKEN, exception);
        } catch (JwtException exception) {
            throw new BusinessException(AuthErrorCode.GOOGLE_UNAVAILABLE, exception);
        }
    }

    private static JwtDecoder createIdTokenDecoder(
            RestTemplate restTemplate,
            GoogleOAuthProperties properties
    ) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(JWK_SET_URL)
                .restOperations(restTemplate)
                .build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(),
                new JwtClaimValidator<Object>(
                        JwtClaimNames.ISS,
                        issuer -> issuer != null && ALLOWED_ISSUERS.contains(issuer.toString())
                ),
                new JwtClaimValidator<Collection<String>>(
                        JwtClaimNames.AUD,
                        audience -> audience != null && audience.contains(properties.clientId())
                )
        ));
        return decoder;
    }

    private String exchangeCode(String authorizationCode, String redirectUri) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", properties.clientId());
        form.add("client_secret", properties.clientSecret());
        form.add("redirect_uri", redirectUri);
        form.add("code", authorizationCode);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        try {
            GoogleTokenResponse response = restTemplate.postForObject(
                    TOKEN_URL,
                    new HttpEntity<>(form, headers),
                    GoogleTokenResponse.class
            );
            if (response == null || !StringUtils.hasText(response.accessToken())) {
                throw new IllegalStateException("구글 토큰 응답에 Access Token이 없습니다.");
            }
            return response.accessToken();
        } catch (HttpClientErrorException exception) {
            throw new BusinessException(AuthErrorCode.GOOGLE_CODE_INVALID, exception);
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw new BusinessException(AuthErrorCode.GOOGLE_UNAVAILABLE, exception);
        }
    }

    private GoogleUserInfoResponse requestUserInfo(String accessToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(accessToken);
        try {
            return restTemplate.exchange(
                    USER_INFO_URL,
                    HttpMethod.GET,
                    new HttpEntity<>(headers),
                    GoogleUserInfoResponse.class
            ).getBody();
        } catch (RestClientResponseException | ResourceAccessException exception) {
            throw new BusinessException(AuthErrorCode.GOOGLE_UNAVAILABLE, exception);
        }
    }

    private String redirectUri(OAuthClientType clientType) {
        return clientType == OAuthClientType.APP ? properties.appRedirectUri() : properties.redirectUri();
    }

    private void validateConfiguration(OAuthClientType clientType) {
        String redirectUri = redirectUri(clientType);
        String callbackPath = clientType == OAuthClientType.APP ? APP_CALLBACK_PATH : CALLBACK_PATH;
        if (!StringUtils.hasText(properties.clientId())
                || !StringUtils.hasText(properties.clientSecret())
                || !StringUtils.hasText(redirectUri)
                || !redirectUri.endsWith(callbackPath)) {
            throw new BusinessException(GlobalErrorCode.INTERNAL_SERVER_ERROR);
        }
    }
}
