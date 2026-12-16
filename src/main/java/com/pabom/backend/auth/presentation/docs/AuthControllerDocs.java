package com.pabom.backend.auth.presentation.docs;

import com.pabom.backend.auth.presentation.request.SocialTokenLoginRequest;
import com.pabom.backend.config.OpenApiSchemas;
import com.pabom.backend.auth.presentation.response.OAuthAuthorizationUrlResponse;
import com.pabom.backend.auth.presentation.response.OAuthLoginResponse;
import com.pabom.backend.auth.presentation.response.TokenRefreshResponse;
import com.pabom.backend.global.response.ApiResponseBody;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;

@Tag(name = "Auth", description = "OAuth 로그인 및 인증 세션 관리 API")
public interface AuthControllerDocs {

    @Operation(
            summary = "OAuth 로그인 URL 발급",
            description = """
                    provider에 해당하는 로그인 URL과 CSRF 방지용 state 쿠키를 발급합니다.
                    카카오는 account_email, Google은 email 동의를 요청합니다.
                    - 웹: redirect_uri 없이 호출합니다. Provider는 웹 Redirect URI(.../{provider}/callback)로 돌아갑니다.
                    - 앱: redirect_uri에 앱 주소(예: pabom://auth/callback/kakao)를 넘깁니다. 서버 허용 목록(AUTH_APP_REDIRECT_URIS)과 정확히 일치해야 하며,
                      Provider는 백엔드 app-callback으로 돌아간 뒤 앱 주소로 302 이동합니다. 이후 앱이 OAuth Callback API를 code·state로 호출합니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "로그인 URL 발급 성공",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(name = "로그인 URL 발급 성공", value = AUTH_URL_SUCCESS_EXAMPLE)
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "UNSUPPORTED_OAUTH_PROVIDER: 지원하지 않는 OAuth 제공자",
                    content = @Content(
                            mediaType = "application/json",
                            examples = {
                                    @ExampleObject(name = "지원하지 않는 Provider", value = UNSUPPORTED_PROVIDER_EXAMPLE),
                                    @ExampleObject(name = "허용되지 않은 앱 Redirect URI", value = REDIRECT_URI_NOT_ALLOWED_EXAMPLE)
                            }
                    )
            )
    })
    ResponseEntity<ApiResponseBody<OAuthAuthorizationUrlResponse>> issueAuthorizationUrl(
            @Parameter(description = "OAuth 제공자", example = "google", required = true) String provider,
            @Parameter(
                    name = "redirect_uri",
                    description = "앱 로그인일 때만 넘기는 앱 주소. 허용 목록에 있는 값만 가능합니다.",
                    example = "pabom://auth/callback/kakao"
            ) String redirectUri,
            HttpServletRequest request,
            HttpServletResponse response
    );

    @Operation(
            summary = "OAuth Callback",
            description = """
                    OAuth 인증 후 제공자가 반환한 이메일을 필수로 저장하거나 갱신합니다.
                    PENDING_TERMS에는 Signup Token을, ACTIVE에는 Access/Refresh Token을 발급합니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "OAuth 로그인 성공",
                    content = @Content(
                            schema = @Schema(implementation = OAuthLoginResponse.class),
                            examples = {
                                    @ExampleObject(name = "신규 사용자", value = OAUTH_SIGNUP_SUCCESS_EXAMPLE),
                                    @ExampleObject(name = "기존 사용자", value = OAUTH_ACCESS_SUCCESS_EXAMPLE)
                            }
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "VALIDATION_FAILED, KAKAO_CODE_INVALID, GOOGLE_CODE_INVALID, SOCIAL_EMAIL_REQUIRED: 소셜 이메일 누락 또는 공백",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "유효하지 않은 인가 코드", value = OAUTH_CODE_INVALID_EXAMPLE),
                                    @ExampleObject(name = "SOCIAL_EMAIL_REQUIRED", value = CALLBACK_SOCIAL_EMAIL_REQUIRED)
                            }
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "INVALID_SOCIAL_TOKEN: 유효하지 않은 소셜 인증 정보",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(name = "유효하지 않은 소셜 토큰", value = INVALID_SOCIAL_TOKEN_EXAMPLE)
                    )
            ),
            @ApiResponse(
                    responseCode = "429",
                    description = "RATE_LIMITED: 로그인 요청 제한 초과",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(name = "요청 제한 초과", value = RATE_LIMITED_EXAMPLE)
                    )
            ),
            @ApiResponse(
                    responseCode = "502",
                    description = "KAKAO_UNAVAILABLE, GOOGLE_UNAVAILABLE: OAuth Provider 통신 장애",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(name = "OAuth Provider 장애", value = OAUTH_UNAVAILABLE_EXAMPLE)
                    )
            )
    })
    ResponseEntity<OAuthLoginResponse> callback(
            @Parameter(description = "OAuth 제공자", example = "google", required = true) String provider,
            String code,
            String state,
            HttpServletRequest request,
            HttpServletResponse response
    );

    @Operation(
            summary = "앱 OAuth Redirect",
            description = """
                    앱 로그인(login-url에 redirect_uri를 넘긴 경우)에서 Provider가 돌아오는 주소입니다. Provider 콘솔에 등록하는 Redirect URI입니다.
                    state에 담긴 앱 주소를 허용 목록으로 다시 검증한 뒤 302로 이동합니다.
                    - 성공: {앱 주소}?code={code}&state={state}
                    - 실패/취소: {앱 주소}?error={error}&message={error_description}&state={state} (동의 취소는 error=access_denied)
                    state가 없거나 앱 로그인 state가 아니면 이동하지 않고 REDIRECT_URI_NOT_ALLOWED를 응답합니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "302",
                    description = "앱 주소로 이동",
                    headers = @Header(
                            name = "Location",
                            description = "pabom://auth/callback/kakao?code=...&state=...",
                            schema = @Schema(type = "string")
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "REDIRECT_URI_NOT_ALLOWED: state가 없거나 앱 로그인 state가 아니거나 앱 주소가 허용 목록에 없음, UNSUPPORTED_OAUTH_PROVIDER: 지원하지 않는 provider",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "REDIRECT_URI_NOT_ALLOWED", value = APP_CALLBACK_REDIRECT_URI_NOT_ALLOWED_EXAMPLE),
                                    @ExampleObject(name = "UNSUPPORTED_OAUTH_PROVIDER", value = APP_CALLBACK_UNSUPPORTED_PROVIDER_EXAMPLE)
                            }
                    )
            )
    })
    ResponseEntity<Void> appCallback(
            @Parameter(description = "OAuth 제공자", example = "kakao", required = true) String provider,
            @Parameter(description = "Provider 인가 코드") String code,
            @Parameter(description = "login-url에서 발급한 state") String state,
            @Parameter(description = "Provider 오류 코드 (예: access_denied)") String error,
            @Parameter(name = "error_description", description = "Provider 오류 설명") String errorDescription
    );

    @Operation(
            summary = "네이티브 SDK 소셜 토큰 로그인",
            description = """
                    모바일 앱이 카카오 SDK / Google Sign-In SDK로 받은 토큰을 검증하고 로그인을 완료합니다. 인증 헤더는 필요하지 않습니다.
                    - kakao: Body의 accessToken이 필수이며, 카카오 토큰 정보의 app_id가 서버 설정(KAKAO_APP_ID)과 일치해야 합니다.
                    - google: Body의 idToken이 필수이며, Google 공개키 서명, iss(accounts.google.com), aud(서버의 Google Client ID), 만료 시간을 검증합니다.
                    카카오 사용자 정보 또는 Google ID Token에 이메일이 있어야 합니다.
                    앱에서 카카오 account_email 또는 Google email 권한을 요청하세요.
                    응답은 공통 응답 구조이며 success.data는 OAuth Callback 응답과 같습니다.
                    PENDING_TERMS 사용자는 Signup Token을, ACTIVE 사용자는 Access Token과 HttpOnly 쿠키 pabom_rt를 받습니다.
                    """,
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    required = true,
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = SocialTokenLoginRequest.class),
                            examples = {
                                    @ExampleObject(name = "kakao", value = TOKEN_LOGIN_KAKAO_REQUEST),
                                    @ExampleObject(name = "google", value = TOKEN_LOGIN_GOOGLE_REQUEST)
                            }
                    )
            )
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "소셜 토큰 로그인 성공. ACTIVE 사용자에게만 pabom_rt 쿠키를 발급합니다.",
                    headers = @Header(
                            name = "Set-Cookie",
                            description = "ACTIVE 사용자만: pabom_rt=<refresh token>; Path=/api/v1/auth; Max-Age=1209600; HttpOnly; SameSite=Lax",
                            schema = @Schema(type = "string")
                    ),
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.OAuthLoginEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "SIGNUP", summary = "신규·약관 미동의 사용자", value = TOKEN_LOGIN_SIGNUP_SUCCESS),
                                    @ExampleObject(name = "ACCESS", summary = "기존 ACTIVE 사용자", value = TOKEN_LOGIN_ACCESS_SUCCESS)
                            }
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "VALIDATION_FAILED: Body 누락 또는 provider에 필요한 토큰 누락·공백, UNSUPPORTED_OAUTH_PROVIDER: 지원하지 않는 provider, SOCIAL_EMAIL_REQUIRED: 소셜 이메일 누락 또는 공백",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "VALIDATION_FAILED", value = TOKEN_LOGIN_VALIDATION_FAILED),
                                    @ExampleObject(name = "UNSUPPORTED_OAUTH_PROVIDER", value = TOKEN_LOGIN_UNSUPPORTED_PROVIDER),
                                    @ExampleObject(name = "SOCIAL_EMAIL_REQUIRED", value = TOKEN_LOGIN_SOCIAL_EMAIL_REQUIRED)
                            }
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "INVALID_SOCIAL_TOKEN: 만료·위조되었거나 다른 앱(app_id/aud)에 발급된 소셜 토큰",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = @ExampleObject(name = "INVALID_SOCIAL_TOKEN", value = TOKEN_LOGIN_INVALID_SOCIAL_TOKEN)
                    )
            ),
            @ApiResponse(
                    responseCode = "502",
                    description = "KAKAO_UNAVAILABLE, GOOGLE_UNAVAILABLE: OAuth Provider(토큰 정보·사용자 정보·공개키 조회) 통신 장애",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = OpenApiSchemas.ErrorEnvelope.class),
                            examples = {
                                    @ExampleObject(name = "KAKAO_UNAVAILABLE", value = TOKEN_LOGIN_KAKAO_UNAVAILABLE),
                                    @ExampleObject(name = "GOOGLE_UNAVAILABLE", value = TOKEN_LOGIN_GOOGLE_UNAVAILABLE)
                            }
                    )
            )
    })
    ResponseEntity<ApiResponseBody<OAuthLoginResponse>> loginWithToken(
            @Parameter(description = "OAuth 제공자 (kakao, google)", example = "kakao", required = true) String provider,
            SocialTokenLoginRequest request,
            @Parameter(hidden = true) HttpServletRequest httpRequest,
            @Parameter(hidden = true) HttpServletResponse response
    );

    @Operation(
            summary = "Access Token 재발급",
            description = """
                    HttpOnly 쿠키 pabom_rt를 검증하여 Access Token을 재발급하고,
                    Refresh Token을 Rotation하여 쿠키 만료 시간을 다시 14일로 갱신합니다.
                    Authorization Header와 Request Body는 사용하지 않습니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "Access Token 재발급 및 Refresh Token Rotation 성공",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(name = "재발급 성공", value = REFRESH_SUCCESS_EXAMPLE)
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "REFRESH_INVALID 또는 REFRESH_REUSED",
                    content = @Content(
                            mediaType = "application/json",
                            examples = {
                                    @ExampleObject(
                                            name = "유효하지 않은 Refresh Token",
                                            value = REFRESH_INVALID_EXAMPLE
                                    ),
                                    @ExampleObject(
                                            name = "Refresh Token 재사용 감지",
                                            value = REFRESH_REUSED_EXAMPLE
                                    )
                            }
                    )
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "USER_WITHDRAWN 또는 ORIGIN_NOT_ALLOWED",
                    content = @Content(
                            mediaType = "application/json",
                            examples = {
                                    @ExampleObject(
                                            name = "탈퇴 사용자",
                                            value = USER_WITHDRAWN_EXAMPLE
                                    ),
                                    @ExampleObject(
                                            name = "허용되지 않은 Origin",
                                            value = ORIGIN_NOT_ALLOWED_REFRESH_EXAMPLE
                                    )
                            }
                    )
            )
    })
    ResponseEntity<TokenRefreshResponse> refresh(
            @Parameter(hidden = true) String refreshToken,
            @Parameter(hidden = true) HttpServletResponse response
    );

    @Operation(
            summary = "로그아웃",
            description = """
                    pabom_rt가 식별하는 Token Family를 폐기하고 쿠키를 즉시 만료시킵니다.
                    쿠키 또는 Bearer Token이 없거나 이미 폐기된 경우에도 멱등하게 성공합니다.
                    성공 여부는 응답 본문이 아니라 HTTP 204 No Content로 판단합니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "204",
                    description = "로그아웃 성공. 응답 본문은 없으며 pabom_rt 쿠키가 즉시 만료됩니다.",
                    headers = @Header(
                            name = "Set-Cookie",
                            description = "pabom_rt=; Path=/api/v1/auth; Max-Age=0; HttpOnly",
                            schema = @Schema(type = "string")
                    )
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "ORIGIN_NOT_ALLOWED: 허용되지 않은 Origin",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(
                                    name = "허용되지 않은 Origin",
                                    value = ORIGIN_NOT_ALLOWED_LOGOUT_EXAMPLE
                            )
                    )
            )
    })
    ResponseEntity<Void> logout(
            @Parameter(hidden = true) String refreshToken,
            @Parameter(hidden = true) HttpServletResponse response
    );

    String AUTH_URL_SUCCESS_EXAMPLE = """
            {
              "resultType": "SUCCESS",
              "success": {
                "data": {
                  "authorizationUrl": "https://accounts.google.com/o/oauth2/v2/auth?client_id=...&scope=openid%20profile%20email&state=..."
                }
              },
              "error": null,
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/google/login-url"
              }
            }
            """;

    String UNSUPPORTED_PROVIDER_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "UNSUPPORTED_OAUTH_PROVIDER",
                "message": "지원하지 않는 OAuth 제공자입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/naver/login-url"
              }
            }
            """;

    String REDIRECT_URI_NOT_ALLOWED_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "REDIRECT_URI_NOT_ALLOWED",
                "message": "허용되지 않은 Redirect URI입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/kakao/login-url"
              }
            }
            """;

    String APP_CALLBACK_REDIRECT_URI_NOT_ALLOWED_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "REDIRECT_URI_NOT_ALLOWED",
                "message": "허용되지 않은 Redirect URI입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/kakao/app-callback"
              }
            }
            """;

    String APP_CALLBACK_UNSUPPORTED_PROVIDER_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "UNSUPPORTED_OAUTH_PROVIDER",
                "message": "지원하지 않는 OAuth 제공자입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/naver/app-callback"
              }
            }
            """;

    String OAUTH_SIGNUP_SUCCESS_EXAMPLE = """
            {
              "signupToken": "eyJhbGciOi...",
              "expiresIn": 600,
              "isNewUser": true,
              "user": {
                "id": 1,
                "nickname": "파봄 사용자1234",
                "status": "PENDING_TERMS"
              }
            }
            """;

    String OAUTH_ACCESS_SUCCESS_EXAMPLE = """
            {
              "accessToken": "eyJhbGciOi...",
              "expiresIn": 1800,
              "isNewUser": false,
              "user": {
                "id": 1,
                "nickname": "파봄",
                "status": "ACTIVE"
              }
            }
            """;

    String OAUTH_CODE_INVALID_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "GOOGLE_CODE_INVALID",
                "message": "Google 인가 코드가 만료되었거나 유효하지 않습니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/google/callback"
              }
            }
            """;

    String INVALID_SOCIAL_TOKEN_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "INVALID_SOCIAL_TOKEN",
                "message": "유효하지 않은 소셜 토큰입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/google/callback"
              }
            }
            """;

    String TOKEN_LOGIN_KAKAO_REQUEST = """
            {"accessToken":"kakao-sdk-access-token"}
            """;

    String TOKEN_LOGIN_GOOGLE_REQUEST = """
            {"idToken":"eyJhbGciOiJSUzI1NiIs..."}
            """;

    String TOKEN_LOGIN_SIGNUP_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":{"signupToken":"eyJhbGciOi...","expiresIn":600,"isNewUser":true,"user":{"id":1,"nickname":"파봄 사용자1234","status":"PENDING_TERMS"}}},"error":null,"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/kakao/token"}}
            """;

    String TOKEN_LOGIN_ACCESS_SUCCESS = """
            {"resultType":"SUCCESS","success":{"data":{"accessToken":"eyJhbGciOi...","expiresIn":1800,"isNewUser":false,"user":{"id":1,"nickname":"파봄","status":"ACTIVE"}}},"error":null,"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/google/token"}}
            """;

    String TOKEN_LOGIN_VALIDATION_FAILED = """
            {"resultType":"FAIL","success":null,"error":{"code":"VALIDATION_FAILED","message":"요청값이 누락되었거나 올바르지 않습니다.","details":null},"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/kakao/token"}}
            """;

    String TOKEN_LOGIN_UNSUPPORTED_PROVIDER = """
            {"resultType":"FAIL","success":null,"error":{"code":"UNSUPPORTED_OAUTH_PROVIDER","message":"지원하지 않는 OAuth 제공자입니다.","details":null},"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/naver/token"}}
            """;

    String CALLBACK_SOCIAL_EMAIL_REQUIRED = """
            {"resultType":"FAIL","success":null,"error":{"code":"SOCIAL_EMAIL_REQUIRED","message":"소셜 로그인에 이메일 제공이 필요합니다.","details":null},"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/google/callback"}}
            """;

    String TOKEN_LOGIN_SOCIAL_EMAIL_REQUIRED = """
            {"resultType":"FAIL","success":null,"error":{"code":"SOCIAL_EMAIL_REQUIRED","message":"소셜 로그인에 이메일 제공이 필요합니다.","details":null},"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/kakao/token"}}
            """;

    String TOKEN_LOGIN_INVALID_SOCIAL_TOKEN = """
            {"resultType":"FAIL","success":null,"error":{"code":"INVALID_SOCIAL_TOKEN","message":"유효하지 않은 소셜 토큰입니다.","details":null},"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/kakao/token"}}
            """;

    String TOKEN_LOGIN_KAKAO_UNAVAILABLE = """
            {"resultType":"FAIL","success":null,"error":{"code":"KAKAO_UNAVAILABLE","message":"카카오 OAuth 서버와 통신할 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/kakao/token"}}
            """;

    String TOKEN_LOGIN_GOOGLE_UNAVAILABLE = """
            {"resultType":"FAIL","success":null,"error":{"code":"GOOGLE_UNAVAILABLE","message":"Google OAuth 서버와 통신할 수 없습니다.","details":null},"meta":{"timestamp":"2026-10-19T05:00:00","path":"/api/v1/auth/google/token"}}
            """;

    String RATE_LIMITED_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "RATE_LIMITED",
                "message": "로그인 요청 제한을 초과했습니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/google/callback"
              }
            }
            """;

    String OAUTH_UNAVAILABLE_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "GOOGLE_UNAVAILABLE",
                "message": "Google OAuth 서버와 통신할 수 없습니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/google/callback"
              }
            }
            """;

    String REFRESH_SUCCESS_EXAMPLE = """
            {
              "accessToken": "eyJhbGciOi...",
              "expiresIn": 1800
            }
            """;

    String REFRESH_INVALID_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "REFRESH_INVALID",
                "message": "유효하지 않거나 만료된 리프레시 토큰입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/refresh"
              }
            }
            """;

    String REFRESH_REUSED_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "REFRESH_REUSED",
                "message": "이미 사용된 리프레시 토큰입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/refresh"
              }
            }
            """;

    String USER_WITHDRAWN_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "USER_WITHDRAWN",
                "message": "탈퇴한 사용자입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/refresh"
              }
            }
            """;

    String ORIGIN_NOT_ALLOWED_REFRESH_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "ORIGIN_NOT_ALLOWED",
                "message": "허용되지 않은 Origin입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/refresh"
              }
            }
            """;

    String ORIGIN_NOT_ALLOWED_LOGOUT_EXAMPLE = """
            {
              "resultType": "FAIL",
              "success": null,
              "error": {
                "code": "ORIGIN_NOT_ALLOWED",
                "message": "허용되지 않은 Origin입니다.",
                "details": null
              },
              "meta": {
                "timestamp": "2026-10-09T12:00:00",
                "path": "/api/v1/auth/logout"
              }
            }
            """;
}
